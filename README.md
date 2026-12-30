# 让 Android 4.3 老电视跑通现代 HTTPS

> 针对 `Android 4.3 / API 18` 的电视与盒子，补上 **AES-GCM 套件、TLS 1.2 协议、SNI**，让只接受 AEAD 的现代站点能正常握手。
> 改的是系统 `core.jar` 里的 JSSE，系统级生效，可完整回滚。

---

## 适合谁

- 设备是 Android 4.3（`ro.build.version.sdk` = 18）
- 已经 root，`/system` 能 remount 读写
- 现象：App 里 https 站点加载失败、日志里是 `SSLHandshakeException` / `handshake_failure`
- 不想换固件、也不想装 GMS 补丁

不适用：Android 4.4 及以上（原生已有 TLS1.2 + GCM，只需补证书）、iOS、没有 root 的设备。

---

## 一句话原理

4.3 的 JSSE 是「Harmony 老栈 + OpenSSL 1.0.1e」，有三个硬伤：

1. 套件表里 **一个 AES-GCM 都没有**（全是 RC4/3DES/CBC）；
2. 协议表只有 `{SSLv3, TLSv1}`，`setEnabledProtocols(["TLSv1.2"])` 会直接抛异常；
3. `OpenSSLSocketImpl` 只在显式 `setHostname()` 后才发 **SNI**，而它自己的构造函数从不赋值 —— 于是直接用 `SSLSocket` 的库（OkHttp 就是）握手不带 SNI，多域名 CDN 回一张 `CN=localhost` 兜底证书，校验必挂。

把这三件事在 `core.jar` 里补上即可。完整推导与 AOSP 源码对照见 [`docs/HTTPS改造实战.md`](docs/HTTPS改造实战.md)。

---

## 三步上手

```bash
# 1) 备份（务必先做）
adb connect <电视IP>:5555
adb shell "su -c cp /system/framework/core.jar /system/framework/core.jar.bak"

# 2) 按文档生成补丁后的 core.jar（改 4 个类：CipherSuite / NativeCrypto / ProtocolVersion / OpenSSLSocketImpl）

# 3) 刷入并重启
adb push core.jar /data/local/tmp/core_new.jar
adb push scripts/flash_core.sh /data/local/tmp/
adb shell "chmod 755 /data/local/tmp/flash_core.sh"
adb shell "su -c /data/local/tmp/flash_core.sh"
adb reboot
```

回滚：

```bash
adb shell "su -c /data/local/tmp/restore_core.sh"
adb reboot
```

> 首次开机会卡 logo 1~3 分钟：`core.jar` 在 BOOTCLASSPATH 里，缓存失效要重新 odex。**这不是变砖**，别急着拔电。

---

## 目录

```
.
├─ docs/
│  └─ HTTPS改造实战.md     # 完整手册：4 个缺陷、方案比选、7 步实施、两个致命坑
├─ scripts/
│  ├─ flash_core.sh        # 设备端刷入（自动备份 / remount / 清 dalvik-cache）
│  ├─ restore_core.sh      # 回滚
│  ├─ rollback_core.sh     # 回滚备用
│  ├─ ca_install.sh        # 根证书安装（644 / root:root / 自动 remount）
│  ├─ 刷入.ps1             # PC 端一键刷入
│  └─ 验证.ps1             # PC 端一键验证
└─ probe/
   ├─ GcmProbe.java        # 四合一探针：套件 / 协议 / 证书链 / SAN
   └─ WrapProbe.java       # OkHttp 同款路径（createSocket(raw, host, port, true)）端到端
```

探针编译（`--min-api 18`）：

```bash
javac -encoding UTF-8 -d out probe/GcmProbe.java
d8 --min-api 18 --output out out/GcmProbe.class
# 打成 jar 后：
adb push GcmProbe.jar /data/local/tmp/
adb shell "ANDROID_DATA=/data/local/tmp/dd dalvikvm -cp /data/local/tmp/GcmProbe.jar GcmProbe"
```

`ANDROID_DATA` 指向的目录必须**已存在且可写**，否则 dalvikvm 会直接 SIGSEGV —— 这个报错看起来像“补丁把系统搞崩了”，其实是环境问题。

---

## 两个必看的坑

1. **注入点落在 `goto` 之后 = 死代码**。dex 校验全过、运行时根本不执行，表现为“改了但没生效”。验证方法：反射打印 `CipherSuite.SUPPORTED_CIPHER_SUITES` 的长度，长度没变就是没跑。
2. **`byte` 形参会被 Dalvik 校验器拒绝**，报 `VerifyError: register type 8, wanted 13`。把形参改 `int`，方法内 `int-to-byte`。

---

## 边界

- WebView 不一定受益：Chromium 自带 TLS 栈，不走 Java JSSE。
- 没有 ChaCha20：OpenSSL 1.0.1e 不带。
- 只解决 TLS 层。如果影视壳加载不出来是「接口 jar 用了 API19+ 的类」，那是另一层问题（见文档第九节）。

---

## 免责声明

- 本项目仅供**学习与研究**，不提供任何固件、系统镜像、影视接口包或站源。
- 修改 `core.jar` 属于系统级改动，操作不当可能导致设备无法开机。请先完整备份并确认自己有能力回滚。
- 请在**自己拥有的设备**上操作。因使用本方案造成的任何损失，作者不承担责任。
- 文档中的站点已脱敏为「站点 A/B/C/D」。

## License

[MIT](LICENSE)
