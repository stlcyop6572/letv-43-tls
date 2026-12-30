import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.PrintStream;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

/**
 * 老安卓 TLS 全变量探针：GCM / 协议 / 证书 / SNI 四件事分开判定。
 * 用法： dalvikvm -cp gcmprobe.jar GcmProbe [host1 host2 ...]
 *      （不带参数则测默认站点清单）
 */
public class GcmProbe {
    static final PrintStream o = System.out;
    static final String[] DEFAULT_HOSTS = {
            // 只收 AEAD（AES-GCM）套件的现代站点，用来验证补丁前后差异
            "www.cloudflare.com",
            "api.github.com",
            "www.baidu.com",
            "www.qq.com"
    };

    public static void main(String[] args) {
        try {
            o.println("=== 1. 系统支持的 GCM 套件 ===");
            SSLContext def = SSLContext.getInstance("TLS");
            def.init(null, null, null);
            SSLSocket probe = (SSLSocket) def.getSocketFactory().createSocket();
            String[] sup = probe.getSupportedCipherSuites();
            List<String> gcm = new ArrayList<String>();
            for (int i = 0; i < sup.length; i++) {
                if (sup[i].indexOf("GCM") >= 0) {
                    gcm.add(sup[i]);
                    o.println("  [GCM] " + sup[i]);
                }
            }
            o.println("  GCM 套件数 = " + gcm.size() + " / 总套件数 = " + sup.length);
            o.println("  -> " + (gcm.size() == 0 ? "未打补丁（GCM=0）" : "补丁已生效"));

            o.println("=== 2. 协议 ===");
            o.print("  supported : ");
            String[] sp = probe.getSupportedProtocols();
            for (int i = 0; i < sp.length; i++) o.print(sp[i] + (i == sp.length - 1 ? "" : ", "));
            o.println();
            o.print("  default   : ");
            String[] ep = probe.getEnabledProtocols();
            for (int i = 0; i < ep.length; i++) o.print(ep[i] + (i == ep.length - 1 ? "" : ", "));
            o.println();
            boolean has12 = false;
            for (int i = 0; i < sp.length; i++) if ("TLSv1.2".equals(sp[i])) has12 = true;
            o.println("  -> TLSv1.2 " + (has12 ? "已注册" : "缺失"));
            probe.close();

            String[] hosts = DEFAULT_HOSTS;
            if (args != null && args.length > 0) hosts = args;
            String[] suites = gcm.size() > 0 ? gcm.toArray(new String[gcm.size()]) : null;

            for (int h = 0; h < hosts.length; h++) {
                o.println();
                o.println("########## " + hosts[h] + ":443 ##########");
                handshake(hosts[h], 443, suites, false);
                handshake(hosts[h], 443, suites, true);
            }

            o.println();
            o.println("=== 判定方法 ===");
            o.println("  A 段（严格证书）失败 + B 段（忽略证书）成功  => 套件与协议没问题，是证书链/SNI 问题");
            o.println("  A、B 都失败且报密码套件相关                     => 服务端只收 AEAD，补丁未生效");
            o.println("  A 成功                                         => 该站已完全可用");
        } catch (Throwable t) {
            o.println("FATAL: " + t);
            t.printStackTrace(o);
        }
    }

    static void handshake(String host, int port, String[] suites, boolean permissive) {
        o.println(permissive ? "  -- B 段：忽略证书校验（只为看能否握手成功）"
                             : "  -- A 段：正常证书校验");
        SSLSocket s = null;
        try {
            SSLContext ctx;
            if (permissive) {
                ctx = SSLContext.getInstance("TLS");
                ctx.init(null, new TrustManager[] { new TrustAll() }, null);
            } else {
                ctx = SSLContext.getInstance("TLS");
                ctx.init(null, null, null);
            }
            s = (SSLSocket) ctx.getSocketFactory().createSocket(host, port);
            s.setSoTimeout(15000);
            if (suites != null && suites.length > 0) s.setEnabledCipherSuites(suites);
            try {
                s.setEnabledProtocols(new String[] { "TLSv1.2" });
            } catch (Throwable t) {
                o.println("     [注] setEnabledProtocols(TLSv1.2) 被拒: " + t);
            }
            s.startHandshake();

            SSLSession se = s.getSession();
            o.println("     OK  protocol=" + se.getProtocol() + "  cipher=" + se.getCipherSuite());

            try {
                Certificate[] chain = se.getPeerCertificates();
                o.println("     证书链长度 = " + chain.length);
                X509Certificate leaf = (X509Certificate) chain[0];
                o.println("     leaf  subject = " + leaf.getSubjectDN().getName());
                o.println("     leaf  issuer  = " + leaf.getIssuerDN().getName());
                o.println("     leaf  有效期 = " + leaf.getNotBefore() + "  ~  " + leaf.getNotAfter());
                o.println("     chain root    = " + ((X509Certificate) chain[chain.length - 1]).getSubjectDN().getName());
                o.println("     主机名匹配 (SAN/CN) = " + (matchHost(host, leaf)
                        ? "PASS" : "FAIL（证书不覆盖该域名）"));
            } catch (Throwable t) {
                o.println("     读证书失败: " + t);
            }
        } catch (Throwable t) {
            String msg = t.getMessage();
            o.println("     FAIL " + t.getClass().getName() + (msg == null ? "" : ": " + msg));
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) { }
        }
    }

    /** 自己按 SAN/CN 做主机名校验，避免依赖各版本行为不一致的默认 verifier */
    static boolean matchHost(String host, X509Certificate cert) {
        String h = host.toLowerCase();
        try {
            java.util.Collection<List<?>> sans = cert.getSubjectAlternativeNames();
            if (sans != null) {
                for (List<?> item : sans) {
                    if (item == null || item.size() < 2) continue;
                    Object type = item.get(0);
                    Object val = item.get(1);
                    if (!(type instanceof Integer)) continue;
                    if (((Integer) type).intValue() != 2) continue; // 2 = dNSName
                    if (val != null && wildcardMatch(h, val.toString().toLowerCase())) return true;
                }
                // 有 SAN 就只看 SAN，不回退 CN
                return false;
            }
        } catch (Throwable ignored) { }
        String dn = cert.getSubjectDN().getName();
        int i = dn.indexOf("CN=");
        if (i >= 0) {
            String cn = dn.substring(i + 3);
            int comma = cn.indexOf(',');
            if (comma > 0) cn = cn.substring(0, comma);
            return wildcardMatch(h, cn.trim().toLowerCase());
        }
        return false;
    }

    static boolean wildcardMatch(String host, String pattern) {
        if (pattern.startsWith("*.")) {
            String suffix = pattern.substring(1); // ".example.com"
            if (!host.endsWith(suffix)) return false;
            String head = host.substring(0, host.length() - suffix.length());
            return head.length() > 0 && head.indexOf('.') < 0;
        }
        return host.equals(pattern);
    }

    static class TrustAll implements X509TrustManager {
        public void checkClientTrusted(X509Certificate[] c, String a) { }
        public void checkServerTrusted(X509Certificate[] c, String a) { }
        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
