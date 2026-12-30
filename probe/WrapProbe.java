import javax.net.ssl.*;
import java.net.*;
import java.io.*;
import java.security.cert.X509Certificate;

public class WrapProbe {
    public static void main(String[] a) throws Exception {
        String[] hosts = {"www.cloudflare.com", "www.baidu.com", "www.qq.com"};
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, null, null);
        SSLSocketFactory f = ctx.getSocketFactory();
        for (String h : hosts) {
            System.out.println("########## " + h + " (OkHttp 路径：套接字包装) ##########");
            try {
                Socket raw = new Socket();
                raw.connect(new InetSocketAddress(h, 443), 10000);
                raw.setSoTimeout(15000);
                SSLSocket s = (SSLSocket) f.createSocket(raw, h, 443, true);
                s.startHandshake();
                System.out.println("  握手 OK  " + s.getSession().getProtocol() + " / " + s.getSession().getCipherSuite());
                java.security.cert.Certificate[] ch = s.getSession().getPeerCertificates();
                X509Certificate leaf = (X509Certificate) ch[0];
                String dn = leaf.getSubjectDN().getName();
                System.out.println("  leaf = " + dn + "  (链长 " + ch.length + ")");
                String req = "GET / HTTP/1.0\r\nHost: " + h + "\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n";
                s.getOutputStream().write(req.getBytes("UTF-8"));
                s.getOutputStream().flush();
                BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
                String line = br.readLine();
                System.out.println("  HTTP = " + line);
                br.close(); s.close();
            } catch (Exception e) {
                System.out.println("  FAIL " + e);
            }
        }
    }
}
