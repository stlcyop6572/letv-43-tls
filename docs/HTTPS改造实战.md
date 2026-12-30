# 让 Android 4.3 的老电视跑通现代 HTTPS —— 实战记录（发布版）

> 设备：某国产电视（MStar 方案，Android 4.3 / API18，固件自带 root）
> 目标：让影
>
> <u>视壳</u>
>
> 能加载只接受 AEAD 的现代 HTTPS 站点
> 状态：已实施并上机验证通过
> 说明：本文已隐去具体站点域名、内网地址与本地路径，仅保留可复现的技术细节。



***

## 一、先看结论



| 项目    | 内容                                                                             |
| ----- | ------------------------------------------------------------------------------ |
| 改动位置  | 系统 `/system/framework/core.jar`（4 个类）+ `/system/etc/security/cacerts/`（3 张根证书） |
| 体积变化  | jar 净增约 6 KB，证书约 4.9 KB                                                        |
| 生效范围  | 全系统：`HttpsURLConnection`、`OkHttp`、`HttpClient`、任何走 Java JSSE 的 App             |
| 不改的部分 | App 自身、`libssl.so`、内核；不需要 GMS、不需要 Xposed                                       |
| 风险    | 改 bootclasspath 内的 jar，操作失误会开不了机，但可完整回滚（见第七节）                                  |

一句话：**4.3 的 JSSE 是「Harmony 老栈 + OpenSSL 1.0.1e」，缺 GCM 套件、缺 TLS1.2 协议项，而且握手不发 SNI**。把这三件事在 `core.jar` 里补上，HTTPS 就通了。



***

## 二、动手前的设备基线

不同机型细节不同，但下面这几项必须先确认，否则后面全是白忙：



| 检查项                                  | 为什么必须确认                          |
| ------------------------------------ | -------------------------------- |
| `su` 可用（`su -c id` 返回 uid=0）         | 改 `/system` 必须 root              |
| `/system` 能 remount rw，且剩余空间 > 10 MB | 本次只需约 11 KB，但要有写入余量              |
| `/data` 可写                           | 存放临时脚本与探针                        |
| `ro.build.version.sdk` = 18          | 本方案只针对 API18                     |
| 固件自带 `su` 还是后装                       | 自带 setuid 的最省事；后装的要确认 root 是完整权限 |

本次设备：MStar 方案四核 A9、2 GB/8 GB、`userdebug` 构建、`ro.debuggable=1`、SELinux 为 Disabled、固件自带 `/system/xbin/su`。



***

## 三、为什么 4.3 打不开 HTTPS

不是「证书太老」这么简单。对着 AOSP `android-4.3_r1` 源码逐条核对后，一共 4 个缺陷：

### 1. 套件表里一个 AES-GCM 都没有

`CipherSuite` 的表来自 2011 年 Harmony 时期，全是 RC4 / 3DES / CBC。现代站点基本只收 AEAD，于是握手直接 `handshake_failure`。

### 2. native 侧标准名 ↔ OpenSSL 名映射缺项

`NativeCrypto` 里的 `STANDARD_TO_OPENSSL_CIPHER_SUITES` 没有 GCM 条目。即使 Java 层加了套件名，native 也认不出来。`libssl.so` 本身是支持的，只需补映射。

### 3. 协议表里没有 TLS1.2

`ProtocolVersion` 的 `supportedProtocols` 只有 `{SSLv3, TLSv1}`。这时即便手动 `setEnabledProtocols(["TLSv1.2"])` 也会抛 `IllegalArgumentException`。

### 4. 握手不发 SNI + 默认值太老（最隐蔽的一条）

`OpenSSLSocketImpl.java`：



* 第 312–313 行：只有 `hostname != null` 才调 `SSL_set_tlsext_host_name()`；

* 第 807–808 行：`hostname` 唯一的赋值点是 `setHostname()`，**构造函数从不赋值**。

结果：框架自己的 `HttpsURLConnection` 会调 `setHostname`，**而任何直接用&#x20;**`SSLSocket`**&#x20;的库（OkHttp 正是）握手不带 SNI**。多域名 CDN 拿不到 SNI 就回一张兜底证书（`CN=``localhost` 一类），证书校验必挂。

同时第 178–179 行 `init()` 取的是 native `getDefaultProtocols()` / `getDefaultCipherSuites()`，默认只有 TLS1.0 + 15 个老套件（含 RC4、DES、export 级）。

> 复现手法：电脑端加 
>
> `-Djsse.enableSNIExtension=false`
>
> ，得到的 
>
> `CN=`
>
> `localhost`
>
>  与握手失败和电视上一模一样；再用 
>
> `ping`
>
>  比对，确认两端解析到同一 IP，排除 DNS 污染，锁定为客户端行为差异。这一步很关键，否则容易误判成「网络问题」。



***

## 四、方案比选：为什么最后动 core.jar



| 方案                                                          | 结论 | 原因                                              |
| ----------------------------------------------------------- | -- | ----------------------------------------------- |
| 装 GMS 的 `ProviderInstaller` 升级 Conscrypt                    | ✗  | 这类老电视没有 GMS，也装不上                                |
| 只强制 `TLSv1.2`                                               | ✗  | 服务端只收 AEAD，套件仍是 CBC，照样失败                        |
| Conscrypt 塞进 `framework.jar` / 新开 bootclasspath jar（俗称「重版」） | ✗  | 结构上不可行：与已有 JSSE provider 冲突，bootclasspath 改动面太大 |
| 重新编一个低 minSdk 的影视壳                                          | ✗  | 依赖的一批私有 AAR 拿不到，编不出来                            |
| **改&#x20;**`core.jar`**&#x20;里的 JSSE**（本方案）                 | ✓  | 只动 4 个类，系统级生效，体积 +6 KB，可完整回滚                    |

补充：`-Xbootclasspath:` 在个别固件上会直接 SIGSEGV，**没法免重启试跑**，每轮验证都要刷入 + 重启（约 2\~3 分钟到桌面）。



***

## 五、实施步骤（可复现）

### 第 0 步：备份



```
adb connect <电视IP>:5555
adb shell "su -c cp /system/framework/core.jar /system/framework/core.jar.bak"
```

工具链：`smali/baksmali 2.5.2`、JDK 8、`d8`、任意新版 `android.jar`（编译用 android-34，加 `--min-api 18`）。

### 第 1 步：反编译并定位 4 个类

`baksmali d core.jar` 后只改这 4 个：



| 类                            | 改什么                                      |
| ---------------------------- | ---------------------------------------- |
| `.../jsse/CipherSuite`       | `<clinit>` 注入 `installGcmSuites()`       |
| `.../jsse/NativeCrypto`      | `<clinit>` 注入 `installGcmCipherSuites()` |
| `.../jsse/ProtocolVersion`   | `<clinit>` 注入 `installModernProtocols()` |
| `.../jsse/OpenSSLSocketImpl` | 构造函数补 `hostname`；`init()` 换默认值来源         |

### 第 2 步：注册 8 个 AES-GCM 套件

在 `CipherSuite` 里新增 `gcm(...)` 与 `addProtocol(...)`，注册：



* `TLS_ECDHE_ECDSA_WITH_AES_128/256_GCM_SHA256/384`

* `TLS_ECDHE_RSA_WITH_AES_128/256_GCM_SHA256/384`

* `TLS_DHE_RSA_WITH_AES_128/256_GCM_SHA256`

* `TLS_RSA_WITH_AES_128/256_GCM_SHA256`

然后重建 `SUPPORTED_CIPHER_SUITES` / `SUPPORTED_CIPHER_SUITE_NAMES` / `DEFAULT_CIPHER_SUITES`（GCM 排最前）。

> **坑 1（最坑）**
>
> ：调用点如果插在循环 
>
> `goto`
>
>  之后，就是
>
> **不可达代码**
>
> ——dex 校验全过、运行时根本不执行，表现为「改了但没生效」。必须把循环退出分支改指向新增标签，
>
> `invoke-static installGcmSuites()`
>
>  放在该标签之后。
> 验证方法：反射打印 
>
> `CipherSuite.SUPPORTED_CIPHER_SUITES`
>
>  的长度，改前 27、改后应变大；长度没变就是没执行。
> **坑 2**
>
> ：
>
> `gcm(...)`
>
>  形参原本是 
>
> `B`
>
> （byte），Dalvik 校验器会拒绝 
>
> `const/16`
>
>  传 byte，报 
>
> `VerifyError: register type 8, wanted 13`
>
> 。改成 
>
> `I`
>
>  并在方法内 
>
> `int-to-byte`
>
>  即可。

### 第 3 步：native 名字映射

`NativeCrypto.<clinit>` 注入 `installGcmCipherSuites()`，双向写 `STANDARD_TO_OPENSSL_CIPHER_SUITES` / `OPENSSL_TO_STANDARD_CIPHER_SUITES`，重建 `SUPPORTED_CIPHER_SUITES`（本次实测 61 条）。

### 第 4 步：补协议

`ProtocolVersion.<clinit>` 注入 `installModernProtocols()`，`supportedProtocols` 重建为 `{TLSv1.2, TLSv1.1, TLSv1, SSLv3}`。

### 第 5 步：修 SNI 与默认值



* 三个带 host 的构造函数末尾补 `iput-object p1/p2 → hostname`；

* `init()` 里两处 `invoke-static NativeCrypto.getDefault*` 换成 `invoke-virtual {p1} SSLParametersImpl->getEnabledProtocols()/getEnabledCipherSuites()`。

### 第 6 步：补根证书

老系统自带的根证书库停更很久，目标站的证书链基本都收敛到较新的公共根。按需往 `/system/etc/security/cacerts/` 放 `<subject_hash>.0`，权限 644、属主 root:root。

本次补了 3 张（ISRG Root X1、ISRG Root X2、USERTrust RSA），覆盖 Let's Encrypt 与 ZeroSSL 两套体系。

注意事项：



* 这些老机器上没有 `openssl`，证书哈希要用 Java 算（`MessageDigest` 取 MD5，再反转字节序输出十六进制）；

* 系统里没有 `md5sum`/`sed`/`head`/`tail`，脚本里不要用；

* 脚本流程：remount rw → 文件不存在才复制 → chmod 644 → chown root:root → sync → remount ro。

### 第 7 步：刷入



```
adb push core.jar /data/local/tmp/core_new.jar
adb push flash_core.sh /data/local/tmp/
adb shell "chmod 755 /data/local/tmp/flash_core.sh"
adb shell "su -c /data/local/tmp/flash_core.sh"
adb reboot
```

脚本要做四件事：自动备份 `core.jar.bak`（已存在则不覆盖）、remount、替换、清 dalvik-cache。

> **卡 logo 不等于变砖**
>
> ：
>
> `core.jar`
>
>  在 BOOTCLASSPATH 里，缓存失效后要重新 odex，首次开机 1~3 分钟属正常，别急着拔电。



***

## 六、实测结果



| 站点            | 结果 | 说明                                                    |
| ------------- | -- | ----------------------------------------------------- |
| 站点 A（H5 前端）   | ✅  | TLS1.2 / ECDHE-ECDSA-AES128-GCM，链 4 层，SAN 匹配，HTTP 200 |
| 站点 B（JSON 接口） | ✅  | TLS1.2 / GCM，链 4 层，SAN 匹配，HTTP 200                    |
| 站点 C（普通站点）    | ✅  | TLS1.2 / GCM，链 3 层，SAN 匹配，HTTP 307（正常跳转）              |
| 站点 D（老接口）     | ❌  | 对方证书已过期，握手与 GCM 均 OK，只差有效期，与本机无关                      |

验证要覆盖两条 socket 路径：`createSocket(host, port)` 直连，和 `createSocket(rawSocket, host, port, true)`——**后者才是 OkHttp 真实走的那条**，只测前者容易得出「已修好」的错误结论。

### 探针写法（要点）



```
// 1) 套件与协议：把 SSLContext("TLS") 的 supported/enabled 打出来
// 2) 证书链：getSession().getPeerCertificates() 逐层打印 Subject/Issuer/有效期
// 3) SAN 校验：HostnameVerifier 显式校验目标域名
// 4) 端到端：以上面两条 socket 路径各发一次 HEAD/GET，比对状态码
```

在设备上跑探针时要注意：`ANDROID_DATA` 目录必须**已存在且可写**，否则 dalvikvm 直接 SIGSEGV（报错看起来像补丁把系统搞崩了，其实是环境问题）。



***

## 七、回滚



```
adb shell "su -c cp /system/framework/core.jar.bak /system/framework/core.jar"
adb reboot
```

最坏情况：遥控硬恢复，或用官方强刷包只刷 `system` + `tvconfig` 两个分区（前提是刷机包结构与分区表未被改动）。



***

## 八、边界与已知限制



1. **WebView 不一定受益**：Chromium 自带 TLS 栈和证书校验，不走 Java JSSE。

2. **没有 ChaCha20**：OpenSSL 1.0.1e 不带；只要目标站收 AES-GCM 就不影响。

3. **默认套件表仍保留老套件**：GCM 已排最前，服务端一般优先选 GCM；未做「剔除 RC4/DES」的清理，属可选优化。

4. **单站证书过期**是对方问题，与本机无关；临时可以走明文接口绕开，但明文有被劫持风险。

5. `-Xbootclasspath:`**&#x20;可能 SIGSEGV**，无法免重启试跑，每轮验证都要刷机重启。



***

## 九、HTTPS 修好了，不等于影视壳就能用（重要分界）

这条常被混为一谈，实际是两层问题：



| 层         | 现象                                                                                                          | 根因                                                                                                        |
| --------- | ----------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------- |
| TLS 层（本文） | 握手失败、拿到兜底证书                                                                                                 | 4.3 的 JSSE 缺 GCM / TLS1.2 / SNI —— **已修**                                                                 |
| 爬虫 jar 层  | 站点列表全空，日志 `ClassNotFoundException: com.github.catvod.spider.Init`、`NoClassDefFoundError: java.util.Objects` | 现用接口包按 **API19+** 编译：入口类名不同（`InitOrigin` vs `Init`），且用了 `java.util.Objects`、`StandardCharsets` 等 4.3 没有的类 |

壳的 jar 加载规则（以 FongMi 系 2.5.0 为例）很固定：



| 规则   | 内容                                                                                                        |
| ---- | --------------------------------------------------------------------------------------------------------- |
| 加载器  | `new DexClassLoader(jar, 优化目录, null, App.getClassLoader())`，父加载器是 App，jar 里可直接用 App 的 `Spider`、`OkHttp`   |
| 入口   | 反射调 `com.github.catvod.spider.Init.init(Context)`，必须 **static public**                                    |
| 站点映射 | `api` 为 `csp_XXX` → 类名 `com.github.catvod.spider.XXX`，需 public 无参构造、继承 `com.github.catvod.crawler.Spider` |
| 初始化  | 之后调 `spider.init(Context, ext)`，所以 `init(Context,String)` 必须有                                             |

Spider 契约：`homeContent(boolean)`、`homeVideoContent()`、`categoryContent(String,String,boolean,HashMap)`、`detailContent(List)`、`searchContent(String,boolean)`、`searchContent(String,boolean,String)`、`playerContent(String,String,List)`、`liveContent()`、`proxyLocal(Map)`、`action(String)`、`destroy()`。

让第三方接口包在 API18 上跑起来的适配思路（不改爬虫规则）：



1. 补入口类 `Init`（`static init(Context)` → 转发给包内原有的 `InitOrigin`）；

2. 把 `java.util.Objects`、`java.nio.charset.StandardCharsets` 的引用**重定向到自建类**；

3. 其余 `java.nio.file.*`、`java.util.stream.*`、`java.util.function.*` 若集中在「读本地文件 / 流处理」的旁支，不走到就不报错，等真报错再定向处理。

> **关键教训**
>
> ：
>
> `java.*`
>
>  包下的类
>
> **不能**
>
> 靠 jar 里放同名 shim 解决（系统不会认可 App 侧定义），必须改成引用重定向。这一步花的时间最多。



***

## 十、源码依据



* JSSE 源码：`https://android.googlesource.com/platform/libcore/+/android-4.3_r1/luni/src/main/java/org/apache/harmony/xnet/provider/jsse/<File>.java?format=TEXT`（返回 base64，需解码）

* GitHub 上 `aosp-mirror` 的对应分支 raw 是 404，别在那儿找

* 重点看 `OpenSSLSocketImpl.java`（SNI 与默认值）、`SSLParametersImpl.java`（默认套件来源）、`CipherSuite.java`（静态表）

**一个建议**：改任何 smali 之前，先把对应版本的 AOSP 源码拉下来读一遍。本次前几版补丁之所以「看着生效其实没生效」，就是因为只读 smali 反推逻辑，没核对 `<clinit>` 的执行路径与字段赋值时机。