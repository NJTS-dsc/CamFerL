package org.camferl;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.net.URLDecoder;
import java.util.Locale;

/**
 * Monitor y mando a distancia por WiFi, sin instalar nada en el otro lado:
 * el movil sirve el preview (con las cebras y el peaking ya dibujados) y una
 * pagina que repite todos los ajustes de la app, adaptada a movil o PC.
 *
 *   http://IP:8080            preview + panel completo
 *   http://IP:8080/stream     solo el chorro MJPEG (VLC, OBS, navegador)
 *   http://IP:8080/state      estado en JSON (lo consulta la pagina)
 *   http://IP:8080/cmd?c=x&v=n  ejecuta un ajuste y devuelve el estado
 *   http://IP:8080/snapshot.jpg  una foto suelta
 */
public class MonitorServer {

    public static final int PORT = 8080;
    private static final int MAX_CLIENTS = 16;  // peticiones a la vez (estado, ajustes, flujo)
    private static final int MAX_STREAMS = 4;   // espectadores del video a la vez
    // si el flujo lleva tanto sin imagen nueva se repite la ultima: asi se
    // detectan los navegadores que ya no estan (p. ej. al girar o cambiar de red)
    private static final long KEEPALIVE_MS = 1500;

    /** Lo implementa MainActivity para ejecutar ajustes y dar el estado. */
    public interface Handler {
        String stateJson();
        String command(String cmd, String value);
    }

    private ServerSocket server;
    private Thread acceptThread;
    private volatile boolean running = false;
    private volatile byte[] frame;
    private final java.util.concurrent.atomic.AtomicInteger clients = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger streams = new java.util.concurrent.atomic.AtomicInteger();
    private volatile Handler handler;
    private volatile MonitorVideo video;

    /** Video H.264 que se sirve en /video (lo arranca y para MainActivity). */
    public void setVideo(MonitorVideo v) { video = v; }

    public boolean isRunning() { return running; }

    /** Espectadores del video: sin nadie mirando no se gasta CPU sacando fotos. */
    public int clients() { return streams.get(); }

    public void setHandler(Handler h) { handler = h; }

    public synchronized boolean start() {
        if (running) return true;
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(PORT));
        } catch (IOException e) {
            stop();
            return false;
        }
        running = true;
        acceptThread = new Thread(this::acceptLoop, "CamFerL-monitor");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return true;
    }

    public synchronized void stop() {
        running = false;
        frame = null;
        if (server != null) {
            try { server.close(); } catch (IOException ignored) { }
        }
        server = null;
        acceptThread = null;
    }

    public void push(byte[] jpeg) {
        if (running) frame = jpeg;
    }

    private void acceptLoop() {
        while (running) {
            Socket s;
            try {
                s = server.accept();
            } catch (IOException e) {
                if (!running) return;
                continue;
            }
            if (clients.get() >= MAX_CLIENTS) {
                try { s.close(); } catch (IOException ignored) { }
                continue;
            }
            clients.incrementAndGet();
            Thread t = new Thread(() -> serve(s), "CamFerL-monitor-client");
            t.setDaemon(true);
            t.start();
        }
    }

    /** Datos minimos de la peticion que hacen falta para filtrar ataques web. */
    private static final class Req {
        String path;
        String host;
        String site;
        boolean camferlHeader;
    }

    private void serve(Socket s) {
        boolean streaming = false;
        try {
            s.setSoTimeout(5000);
            s.setTcpNoDelay(true);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            Req req = readRequest(in);
            if (req == null || req.path == null) return;
            String path = req.path;
            // Una web abierta en el mismo WiFi no debe poder leer ni mandar ordenes
            // a la camara (CSRF/DNS rebinding). VLC/OBS no mandan estas cabeceras
            // y siguen entrando igual.
            if (!requestAllowed(req)) {
                deny(out);
                return;
            }

            if (path.startsWith("/favicon")) {
                out.write(("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            if (path.startsWith("/state")) {
                send(out, "application/json; charset=utf-8",
                        handler == null ? "{}" : handler.stateJson());
                return;
            }
            if (path.startsWith("/cmd")) {
                // el panel manda esta cabecera; un <img> o un enlace externo no puede
                if (!req.camferlHeader) {
                    deny(out);
                    return;
                }
                String cmd = param(path, "c");
                String val = param(path, "v");
                String st = handler == null ? "{}" : handler.command(cmd, val);
                send(out, "application/json; charset=utf-8", st == null ? "{}" : st);
                return;
            }
            if (path.startsWith("/snapshot")) {
                byte[] f = frame;
                if (f == null) {
                    out.write(("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                } else {
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: "
                            + f.length + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.write(f);
                }
                out.flush();
                return;
            }
            if (path.startsWith("/video")) {
                serveVideo(s, out);
                return;
            }
            if (path.startsWith("/stream")) {
                if (streams.incrementAndGet() > MAX_STREAMS) {
                    streams.decrementAndGet();
                    out.write(("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    return;
                }
                streaming = true;
                out.write(("HTTP/1.1 200 OK\r\n"
                        + "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n"
                        + "Cache-Control: no-store\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                byte[] last = null;
                long waitMs = 5;
                long wrote = System.currentTimeMillis();
                while (running && !s.isClosed()) {
                    byte[] f = frame;
                    long now = System.currentTimeMillis();
                    if (f != null && (f != last || now - wrote > KEEPALIVE_MS)) {
                        last = f;
                        wrote = now;
                        out.write("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: "
                                .getBytes(StandardCharsets.US_ASCII));
                        out.write(String.valueOf(f.length).getBytes(StandardCharsets.US_ASCII));
                        out.write("\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        out.write(f);
                        out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                        waitMs = 5;
                    } else {
                        // espera corta: asi el cuadro nuevo sale en cuanto llega
                        // y no se queda parado hasta 200 ms (eso daba tirones)
                        try { Thread.sleep(waitMs); } catch (InterruptedException e) { return; }
                        waitMs = Math.min(25, waitMs + 5);
                    }
                }
                return;
            }
            send(out, "text/html; charset=utf-8", PAGE);
        } catch (IOException ignored) {
        } finally {
            if (streaming) streams.decrementAndGet();
            clients.decrementAndGet();
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    /**
     * Video H.264 en MP4 troceado (fMP4) por HTTP con chunks: el navegador lo
     * lee con fetch() y lo mete en un MediaSource. Un solo hilo (el del
     * codificador) escribe en el socket, asi que los trozos no se mezclan.
     */
    private void serveVideo(Socket s, OutputStream out) throws IOException {
        MonitorVideo mv = video;
        if (mv == null) {
            out.write(("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            return;
        }
        // sin cuadros no hay trozo inicial: se le pide al monitor que saque
        // cuadros mientras tanto
        mv.addWaiter();
        byte[] init;
        try {
            init = mv.waitInit(4000);
        } finally {
            mv.removeWaiter();
        }
        if (init == null || !mv.isRunning() || mv.codecString() == null) {
            out.write(("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            return;
        }
        out.write(("HTTP/1.1 200 OK\r\n"
                + "Content-Type: video/mp4\r\n"
                + "Transfer-Encoding: chunked\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "X-Video-Codec: " + mv.codecString() + "\r\n"
                + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        final Object wlock = new Object();
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        MonitorVideo.Client c = new MonitorVideo.Client() {
            @Override public void send(byte[] data) throws IOException {
                if (data == null || data.length == 0) return;
                synchronized (wlock) {
                    out.write((Integer.toHexString(data.length) + "\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.write(data);
                    out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }
            }
            @Override public void close() { done.countDown(); }
        };
        if (!mv.addClient(c)) {
            try { s.close(); } catch (IOException ignored) { }
            return;
        }
        try {
            done.await();    // hasta que el codificador lo quite o pare el monitor
        } catch (InterruptedException ignored) {
        } finally {
            mv.removeClient(c);
        }
    }

    private void send(OutputStream out, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nContent-Length: " + b.length
                + "\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }

    private void deny(OutputStream out) throws IOException {
        byte[] b = "403".getBytes(StandardCharsets.US_ASCII);
        out.write(("HTTP/1.1 403 Forbidden\r\nContent-Type: text/plain\r\nContent-Length: " + b.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }

    /** Rechaza peticiones cruzadas de navegador y nombres de host raros (DNS rebinding). */
    private static boolean requestAllowed(Req r) {
        if (r.site != null && r.site.equalsIgnoreCase("cross-site")) return false;
        if (r.host != null && !r.host.isEmpty() && !localHost(r.host)) return false;
        return true;
    }

    private static boolean localHost(String host) {
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.startsWith("[")) return true;   // IPv6 literal
        int colon = h.lastIndexOf(':');
        if (colon >= 0) h = h.substring(0, colon);
        if (h.equals("localhost") || h.endsWith(".local")) return true;
        String[] p = h.split("\\.");
        if (p.length != 4) return false;
        for (String s : p) {
            if (s.isEmpty() || s.length() > 3) return false;
            for (int i = 0; i < s.length(); i++) {
                if (!Character.isDigit(s.charAt(i))) return false;
            }
            int n = Integer.parseInt(s);
            if (n < 0 || n > 255) return false;
        }
        return true;
    }

    /** Saca /cmd?c=iso&v=312 -> "iso" / "312". */
    private String param(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return "";
        for (String kv : path.substring(q + 1).split("&")) {
            int eq = kv.indexOf('=');
            if (eq <= 0) continue;
            if (!kv.substring(0, eq).equals(key)) continue;
            try {
                return URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
            } catch (Exception e) {
                return kv.substring(eq + 1);
            }
        }
        return "";
    }

    /** Lee la peticion GET y guarda las cabeceras que usa el filtro de seguridad. */
    private Req readRequest(InputStream in) throws IOException {
        String line = readLine(in);
        if (line == null || !line.startsWith("GET ")) return null;
        int sp = line.indexOf(' ', 4);
        if (sp < 0) return null;
        Req r = new Req();
        r.path = line.substring(4, sp);
        for (int i = 0; i < 64; i++) {
            String h = readLine(in);
            if (h == null || h.isEmpty()) break;
            int c = h.indexOf(':');
            if (c <= 0) continue;
            String name = h.substring(0, c).trim();
            String value = h.substring(c + 1).trim();
            if (name.equalsIgnoreCase("Host")) r.host = value;
            else if (name.equalsIgnoreCase("Sec-Fetch-Site")) r.site = value;
            else if (name.equalsIgnoreCase("X-CamFerL")) r.camferlHeader = value.equals("1");
        }
        return r;
    }

    private String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') return sb.toString();
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 600) return sb.toString();
        }
        return null;
    }

    // La pagina se dibuja desde JS para no repetir HTML: un array describe los
    // controles y draw() los rellena con el estado que llega de /state.
    private static final String PAGE = """
<!doctype html><html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover,user-scalable=no">
<meta name="theme-color" content="#101010"><meta name="mobile-web-app-capable" content="yes">
<title>CamFerL monitor</title>
<style>
:root{--bg:#111;--pn:#1a1a1a;--bt:#242424;--ln:#2e2e2e;--tx:#e2e2e2;--dim:#8c8c8c;--ac:#ffb74d;--rd:#e5352b;--gn:#37e06a}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;height:100%;overflow:hidden;background:#000;overscroll-behavior:none}
body{color:var(--tx);font:14px/1.3 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;-webkit-user-select:none;user-select:none;touch-action:manipulation}
b,.mono{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-variant-numeric:tabular-nums}
button{font:inherit;color:inherit;cursor:pointer}
#app{position:fixed;top:0;right:0;bottom:0;left:0;display:grid;grid-template-rows:auto minmax(0,1fr);grid-template-columns:minmax(0,1fr);
 background:var(--bg);padding:env(safe-area-inset-top) env(safe-area-inset-right) env(safe-area-inset-bottom) env(safe-area-inset-left)}
#bar{display:flex;flex-wrap:wrap;align-items:center;gap:6px 14px;padding:6px 10px;background:#161616;border-bottom:1px solid var(--ln)}
#tcw{display:flex;align-items:center;gap:8px}
#dot{width:10px;height:10px;border-radius:50%;background:#444}
.rec #dot{background:var(--rd);animation:bl 1s steps(2) infinite}
@keyframes bl{50%{opacity:.25}}
#tc{font-size:21px;letter-spacing:.02em}
#ro{flex:1 1 auto;display:flex;gap:2px;overflow-x:auto;scrollbar-width:none;min-width:0}
#ro::-webkit-scrollbar{display:none}
.c{flex:0 0 auto;display:flex;flex-direction:column;align-items:center;padding:2px 9px;border-radius:6px;cursor:pointer;min-width:52px}
.c:active{background:#262626}
.c small{font-size:10px;color:var(--dim)}
.c b{font-size:14px;color:var(--ac);white-space:nowrap}
#sys{display:flex;gap:12px;color:var(--dim);font-size:12px;white-space:nowrap}
#sys b{color:var(--tx);font-size:12px}
#sys .lo b{color:var(--rd)}
#recb{width:44px;height:44px;border-radius:50%;border:3px solid #ddd;background:#000;display:grid;place-items:center;padding:0}
#recb i{width:24px;height:24px;border-radius:50%;background:var(--rd);transition:all .15s}
.rec #recb i{width:16px;height:16px;border-radius:3px}
#main{display:grid;min-height:0;grid-template-columns:minmax(0,1fr);grid-template-rows:auto minmax(0,1fr)}
#view{position:relative;background:#000;overflow:hidden;width:100%;aspect-ratio:var(--asp,1.7778);max-height:56vh}
@supports (height:1dvh){#view{max-height:56dvh}}
#img,#vid{position:absolute;top:0;left:0;width:100%;height:100%;object-fit:contain;display:block;background:#000}
#vid{display:none}
#view::after{content:"";position:absolute;top:0;right:0;bottom:0;left:0;border:3px solid transparent;pointer-events:none}
.rec #view::after{border-color:var(--rd)}
#chips{position:absolute;left:8px;bottom:8px;display:flex;gap:6px;flex-wrap:wrap;pointer-events:none}
#chips span{font:700 11px ui-monospace,Menlo,Consolas,monospace;padding:2px 7px;border-radius:4px;background:rgba(0,0,0,.65);color:var(--ac)}
#chips .w{color:#fff;background:rgba(229,53,43,.85)}
#mt{position:absolute;right:8px;top:8px;bottom:44px;width:16px;display:flex;gap:3px;pointer-events:none;opacity:.95}
#mt span{flex:1;position:relative;background:linear-gradient(0deg,var(--gn) 0 72%,#ffc107 72% 88%,var(--rd) 88%);border-radius:2px;overflow:hidden}
#mt u{position:absolute;left:0;right:0;top:0;height:100%;background:rgba(0,0,0,.78)}
#mt.off{display:none}
#ring{position:absolute;width:76px;height:76px;margin:-38px 0 0 -38px;border:2px solid var(--ac);border-radius:50%;opacity:0;pointer-events:none}
#ring.go{animation:rg 1.2s ease-out}
@keyframes rg{0%{opacity:1;transform:scale(1.5)}25%{transform:scale(1)}80%{opacity:1}100%{opacity:0}}
#lost{position:absolute;top:0;right:0;bottom:0;left:0;display:none;place-items:center;text-align:center;background:rgba(0,0,0,.72);color:#fff;padding:20px}
#lost.on{display:grid}
#lost b{display:block;font-size:16px;margin-bottom:4px;color:var(--ac)}
#fsb{position:absolute;left:8px;top:8px;width:40px;height:40px;border-radius:8px;border:0;background:rgba(0,0,0,.55);font-size:20px}
#panel{display:flex;flex-direction:column;min-height:0;background:var(--pn);border-top:1px solid var(--ln)}
#tabs{display:flex;overflow-x:auto;scrollbar-width:none;border-bottom:1px solid var(--ln);flex:0 0 auto}
#tabs::-webkit-scrollbar{display:none}
#tabs button{flex:1 0 auto;background:none;border:0;border-bottom:3px solid transparent;padding:12px 14px;color:var(--dim);min-height:46px}
#tabs button.on{color:var(--ac);border-bottom-color:var(--ac)}
#pages{flex:1 1 auto;min-height:0;overflow-y:auto;padding:12px 12px calc(14px + env(safe-area-inset-bottom));-webkit-overflow-scrolling:touch}
.pg{display:none;flex-direction:column;gap:14px;max-width:760px;margin:0 auto}
.pg.on{display:flex}
.sl .top{display:flex;align-items:center;gap:8px}
.sl .nm{flex:1;color:#bbb}
.sl .vl{color:var(--ac);font-size:16px}
.sl .rw{display:flex;align-items:center;gap:6px}
.mini{background:var(--bt);border:1px solid #363636;border-radius:6px;padding:3px 10px;font-size:12px;color:var(--ac);min-height:28px}
.st{flex:0 0 44px;height:44px;border-radius:8px;border:1px solid #363636;background:var(--bt);font-size:20px;line-height:1;padding:0}
input[type=range]{flex:1;min-width:0;height:44px;margin:0;background:transparent;-webkit-appearance:none;appearance:none;touch-action:pan-y}
input[type=range]::-webkit-slider-runnable-track{height:4px;border-radius:2px;background:#3a3a3a}
input[type=range]::-moz-range-track{height:4px;border-radius:2px;background:#3a3a3a}
input[type=range]::-webkit-slider-thumb{-webkit-appearance:none;width:28px;height:28px;margin-top:-12px;border-radius:50%;background:var(--ac);border:3px solid #1a1a1a;box-shadow:0 0 0 1px var(--ac)}
input[type=range]::-moz-range-thumb{width:22px;height:22px;border-radius:50%;background:var(--ac);border:3px solid #1a1a1a}
.g{display:grid;grid-template-columns:repeat(auto-fill,minmax(112px,1fr));gap:8px}
.g button{min-height:52px;padding:6px 8px;border-radius:8px;border:1px solid #363636;background:var(--bt);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:1px}
.g button small{font-size:11px;color:var(--ac)}
.g button.on{border-color:var(--ac);color:var(--ac);background:#2b2316}
.g button:active,.st:active,.mini:active{transform:scale(.97)}
.hint{color:var(--dim);font-size:12px}
@media (min-aspect-ratio:5/4){
 #main{grid-template-columns:minmax(0,1fr) clamp(300px,34vw,420px);grid-template-rows:minmax(0,1fr)}
 #view{aspect-ratio:auto;max-height:none;height:100%}
 #panel{border-top:0;border-left:1px solid var(--ln)}
}
@media (max-width:640px){#ro{flex-basis:100%;order:9}#bar{gap:4px 10px}#tc{font-size:19px}#sys{flex:1;justify-content:flex-end}}
@media (max-height:480px){#bar{padding:3px 10px}#tc{font-size:17px}.c{padding:0 8px}#recb{width:36px;height:36px}#recb i{width:18px;height:18px}.rec #recb i{width:12px;height:12px}#tabs button{padding:8px 12px;min-height:38px}}
.fs #main{grid-template-columns:minmax(0,1fr);grid-template-rows:minmax(0,1fr)}
.fs #view{aspect-ratio:auto;max-height:none;height:100%}
.fs #panel{display:none}
@media (prefers-reduced-motion:reduce){.rec #dot,#ring.go{animation:none}}
</style></head><body>
<div id="app">
 <header id="bar">
  <div id="tcw"><i id="dot"></i><b id="tc">00:00:00:00</b></div>
  <div id="ro"></div>
  <div id="sys"></div>
  <button id="recb" aria-label="Grabar o parar"><i></i></button>
 </header>
 <main id="main">
  <section id="view">
   <img id="img" alt="Imagen de la cámara">
   <video id="vid" muted playsinline autoplay aria-label="Vídeo de la cámara"></video>
   <div id="chips"></div>
   <div id="mt" class="off"><span><u></u></span><span><u></u></span></div>
   <i id="ring"></i>
   <div id="lost"><div><b>Sin conexión con la cámara</b>Revisa que la app esté abierta y que los dos estén en la misma red. Reintentando…</div></div>
   <button id="fsb" aria-label="Pantalla completa">&#x26F6;</button>
  </section>
  <aside id="panel"><nav id="tabs"></nav><div id="pages"></div></aside>
 </main>
</div>
<script>
var SL={iso:['ISO',1000,'aeauto'],shut:['Obturación',1000,'aeauto'],ev:['Compensación de exposición','evMax'],
 wb:['Temperatura de color',1000,'wbauto'],tint:['Tinte',200,'wbauto'],zoom:['Zoom',1000],focus:['Foco manual',1000]};
var PAGES=[
 ['exp','Exposición',[['s','iso'],['s','shut'],['s','ev'],['g',[['aelock','Fijar AE','aeL'],['aeauto','AE automático']]]]],
 ['col','Color',[['s','wb'],['s','tint'],['g',[['wblock','Fijar WB','wbL'],['wbauto','WB automático'],['wbpick','Cuentagotas','pick']]],['h','Cuentagotas: toca una zona blanca o gris en la imagen.']]],
 ['opt','Óptica',[['s','zoom'],['s','focus'],['g',[['afmode:0','AF-C',0,'af:0'],['afmode:1','AF-S',0,'af:1'],['afmode:2','Infinito',0,'af:2'],['af','Enfocar al centro']]],['h','Toca la imagen para enfocar en ese punto.']]],
 ['aid','Ayudas',[['g',[['grid','Rejilla','grid'],['level','Nivel','level'],['histo','Histograma','histo'],['zebra','Cebras','zebra'],['peak','Peaking','peak'],['guide','Guías',0,0,'guideTxt']]]]],
 ['vid','Vídeo',[['g',[['res','Resolución',0,0,'res'],['fps','Cuadros',0,0,'fpsT'],['tl','Timelapse','tl'],['timer','Temporizador',0,0,'timerTxt'],['store','Guardar en',0,0,'storeTxt'],['block','Bloques',0,0,'blkTxt'],['foto','Foto']]]]],
 ['aud','Audio',[['g',[['audio','Audio','audio'],['gain','Ganancia',0,0,'gainTxt'],['src','Micrófono',0,0,'src'],['mic','Medir micro']]],['g',[['rechud','Reiniciar HUD del teléfono']]]]]
];
var RO=[['RES','res','vid'],['FPS','fps','vid'],['Obturación','t.shut','exp'],['ISO','t.iso','exp'],['EV','t.ev','exp'],['WB','t.wb','col'],['Tinte','t.tint','col'],['Zoom','t.zoom','opt'],['Foco','t.focus','opt']];
var $=function(i){return document.getElementById(i)};
function el(t,c,x){var e=document.createElement(t);if(c)e.className=c;if(x!=null)e.textContent=x;return e}
var st=null,DEMO=false,seq=0,applied=0,fails=0,busy=false,online=false,hold={},drag={},tm={},last={},sls={},btns=[],roEl=[],tabEl={},pgEl={},peak=0,peakAt=0,dTap=0;
var img=$('img'),vid=$('vid'),view=$('view');

function build(){
 RO.forEach(function(r){var c=el('div','c'),s=el('small',null,r[0]),b=el('b',null,'--');c.appendChild(s);c.appendChild(b);
  c.onclick=function(){tab(r[2])};$('ro').appendChild(c);roEl.push(b)});
 var sys=$('sys');['dk','bt'].forEach(function(k){var s=el('span');s.id=k;sys.appendChild(s)});
 PAGES.forEach(function(p,i){
  var t=el('button',null,p[1]);t.onclick=function(){tab(p[0])};$('tabs').appendChild(t);tabEl[p[0]]=t;
  var pg=el('div','pg');pgEl[p[0]]=pg;$('pages').appendChild(pg);
  p[2].forEach(function(it){
   if(it[0]==='s')pg.appendChild(slider(it[1]));
   else if(it[0]==='h')pg.appendChild(el('div','hint',it[1]));
   else{var g=el('div','g');it[1].forEach(function(b){g.appendChild(button(b))});pg.appendChild(g)}
  });
 });
 tab('exp');
}
function tab(id){for(var k in pgEl){pgEl[k].className='pg'+(k===id?' on':'');tabEl[k].className=k===id?'on':''}
 $('pages').scrollTop=0;try{tabEl[id].scrollIntoView({inline:'center',block:'nearest'})}catch(e){}}
function button(b){
 var x=el('button'),l=el('span',null,b[1]),s=el('small');x.appendChild(l);x.appendChild(s);
 x.onclick=function(){cmd(b[0])};btns.push({e:x,s:s,b:b});return x}
function slider(key){
 var sp=SL[key],row=el('div','sl'),top=el('div','top'),v=el('b','vl','--');
 top.appendChild(el('span','nm',sp[0]));top.appendChild(v);
 if(sp[2]){var a=el('button','mini','AUTO');a.onclick=function(){cmd(sp[2])};top.appendChild(a)}
 var rw=el('div','rw'),mn=el('button','st','−'),pl=el('button','st','+'),r=document.createElement('input');
 r.type='range';r.min=0;r.max=sp[1]==='evMax'?12:sp[1];r.step=1;r.setAttribute('aria-label',sp[0]);
 var stp=key==='ev'?1:(key==='tint'?4:10);
 r.addEventListener('pointerdown',function(){drag[key]=true});
 r.addEventListener('input',function(){hold[key]=Date.now()+900;push(key,r.value)});
 r.addEventListener('change',function(){drag[key]=false;hold[key]=Date.now()+900;clearTimeout(tm[key]);cmd(key,r.value)});
 ['pointerup','pointercancel','blur'].forEach(function(n){r.addEventListener(n,function(){drag[key]=false})});
 function nudge(d){var n=Math.max(+r.min,Math.min(+r.max,+r.value+d));r.value=n;hold[key]=Date.now()+900;push(key,n)}
 mn.onclick=function(){nudge(-stp)};pl.onclick=function(){nudge(stp)};
 rw.appendChild(mn);rw.appendChild(r);rw.appendChild(pl);row.appendChild(top);row.appendChild(rw);
 sls[key]={r:r,v:v};return row}
function push(k,v){var n=Date.now();clearTimeout(tm[k]);
 if(n-(last[k]||0)>90){last[k]=n;cmd(k,v)}else tm[k]=setTimeout(function(){last[k]=Date.now();cmd(k,v)},90)}

function cmd(c,v){
 var p=c,a=c.indexOf(':');if(a>0){v=c.slice(a+1);p=c.slice(0,a)}
 if(DEMO){demoCmd(p,v);return}
 var my=++seq;
 fetch('cmd?c='+encodeURIComponent(p)+(v==null?'':'&v='+encodeURIComponent(v)),{cache:'no-store',headers:{'X-CamFerL':'1'}})
  .then(function(r){return r.json()}).then(function(s){if(my>=applied){applied=my;draw(s)}}).catch(function(){});
}
function poll(){
 if(busy||document.hidden||DEMO)return;busy=true;var my=++seq,ac=window.AbortController?new AbortController():null,
 to=setTimeout(function(){if(ac)ac.abort()},2500);
 fetch('state',{cache:'no-store',signal:ac?ac.signal:undefined}).then(function(r){return r.json()}).then(function(s){
  fails=0;link(true);if(my>=applied){applied=my;draw(s)}
 }).catch(function(){if(++fails>=2)link(false)}).then(function(){clearTimeout(to);busy=false});
}
function link(ok){$('lost').className=ok?'':'on';if(ok&&!online)connect();online=ok}
var vs=null,imgMode=false,vFails=0;
function connect(){if(DEMO)return;if(imgMode){img.src='stream?'+Date.now();return}startVideo()}
img.onerror=function(){if(!DEMO&&imgMode)setTimeout(connect,1500)};
/* ---- video H.264 por fMP4 + MediaSource (si falla, vuelve a las fotos JPEG) ---- */
function stopVideo(){
 var v=vs;if(!v)return;v.off=true;
 if(v.ctl)try{v.ctl.abort()}catch(e){}
 if(v.sb)try{v.sb.abort()}catch(e){}
 if(v.ms)try{if(v.ms.readyState==='open')v.ms.endOfStream('remove')}catch(e){}
 try{if(v.url)URL.revokeObjectURL(v.url)}catch(e){}
 vs=null;
}
function useImg(){
 imgMode=true;var v=vs;if(v){v.off=true;if(v.ctl)try{v.ctl.abort()}catch(e){}vs=null}
 try{if(v&&v.url)URL.revokeObjectURL(v.url)}catch(e){}
 vid.style.display='none';vid.removeAttribute('src');img.style.display='block';
 img.src='stream?'+Date.now();
}
function startVideo(){
 if(DEMO||imgMode)return;
 stopVideo();
 var MS=window.MediaSource||window.WebKitMediaSource;
 if(!MS||!window.fetch||!window.ReadableStream){useImg();return}
 var v={off:false,ctl:new AbortController(),ms:null,sb:null,url:null,q:[],busy:false,got:false,acc:new Uint8Array(0),pend:[],err:false};
 vs=v;
 (async function(){
  try{
   var res=await fetch('video?'+Date.now(),{cache:'no-store',signal:v.ctl.signal});
   if(!res.ok||!res.body)throw new Error('http '+res.status);
   if(v.off)return;
   var codec=res.headers.get('X-Video-Codec')||'avc1.42E01E';
   var ms=new MS();v.ms=ms;v.url=URL.createObjectURL(ms);
   ms.addEventListener('sourceopen',function(){
    if(v.off)return;
    try{
     v.sb=ms.addSourceBuffer(codec);v.sb.mode='segments';
     v.sb.addEventListener('updateend',function(){v.busy=false;pump(v)});
     pump(v);
    }catch(e){v.err=true}
   },{once:true});
   vid.style.display='block';img.style.display='none';
   vid.src=v.url;
   var pl=vid.play();if(pl&&pl.catch)pl.catch(function(){});
   var rd=res.body.getReader();
   while(true){
    var r=await rd.read();if(r.done)break;if(v.off)break;
    feed(v,r.value);
   }
  }catch(e){}
  if(v.off)return;
  if(v.err||(vFails>=2&&!v.got)){useImg();return}
  vFails=v.got?0:vFails+1;
  setTimeout(function(){if(vs===v)startVideo()},800);
 })();
}
function feed(v,chunk){
 var a=new Uint8Array(v.acc.length+chunk.length);a.set(v.acc);a.set(chunk,v.acc.length);v.acc=a;
 while(v.acc.length>=8){
  var sz=((v.acc[0]<<24)|(v.acc[1]<<16)|(v.acc[2]<<8)|v.acc[3])>>>0;
  if(sz<8||v.acc.length<sz)break;
  var bx=v.acc.subarray(0,sz);v.acc=v.acc.slice(sz);
  var t=String.fromCharCode(bx[4],bx[5],bx[6],bx[7]);
  if(t==='ftyp'||t==='moof'){v.pend=[bx]}
  else if(t==='moov'||t==='mdat'){
   v.pend.push(bx);var n=0,i,o=0;
   for(i=0;i<v.pend.length;i++)n+=v.pend[i].length;
   var out=new Uint8Array(n);
   for(i=0;i<v.pend.length;i++){out.set(v.pend[i],o);o+=v.pend[i].length}
   v.pend=[];v.got=true;v.q.push(out);pump(v);
  }
 }
}
function pump(v){
 if(v.off||v.busy||!v.sb||!v.q.length)return;
 if(v.ms.readyState!=='open')return;
 try{v.sb.appendBuffer(v.q.shift());v.busy=true}catch(e){v.busy=false;v.err=true}
}
function vtrim(){
 var v=vs;if(!v||v.off||!v.sb||v.busy)return;
 try{
  var b=v.sb.buffered;if(!b.length)return;
  var ct=vid.currentTime,end=b.end(b.length-1);
  if(end-ct>1.2&&!vid.seeking)vid.currentTime=end-0.35;
  if(b.start(0)<ct-2){v.busy=true;v.sb.remove(0,ct-1)}
 }catch(e){}
}
setInterval(vtrim,500);

function draw(s){
 if(!s||s.rec===undefined)return;
 st=s;s.fpsT=s.fps+' fps';
 $('app').className=(s.rec?'rec':'')+(document.body.dataset.fs?' fs':'');
 $('tc').textContent=s.rec?s.tc:(s.tc||'00:00:00:00');
 roEl.forEach(function(e,i){var k=RO[i][1],v=k.indexOf('t.')===0?(s.t||{})[k.slice(2)]:s[k];
  if(k==='t.iso'&&v)v=String(v).replace('ISO ','');if(k==='fps')v=s.fps;e.textContent=v==null?'--':v});
 $('dk').innerHTML='<span>Disco </span><b>'+(s.freeTxt||'--')+'</b>';
 $('bt').className=s.batt>=0&&s.batt<=15?'lo':'';
 $('bt').innerHTML='<span>Bat </span><b>'+(s.batt<0?'--':s.batt+'%')+'</b> <span>'+(s.battTxt||'')+'</span>';
 if(s.asp>0.2&&s.asp<5)document.documentElement.style.setProperty('--asp',s.asp);
 var ch=[];if(s.aeL)ch.push('AE FIJO');if(s.wbL)ch.push('WB FIJO');if(s.tl)ch.push('TIMELAPSE');
 if(s.guideTxt&&s.guideTxt!=='sin guias')ch.push(s.guideTxt);
 $('chips').innerHTML=ch.map(function(c){return '<span>'+c+'</span>'}).join('')+(s.audio?'':'<span class="w">SIN AUDIO</span>');
 meter(s);
 btns.forEach(function(o){var b=o.b,on=false;
  if(b[3]){var q=b[3].split(':');on=String(s[q[0]])===q[1]}else if(b[2])on=!!s[b[2]];
  o.e.className=on?'on':'';o.s.textContent=b[4]?(s[b[4]]==null?'':s[b[4]]):(b[2]&&!b[3]?(on?'activo':'apagado'):'');
  if(b[0]==='wbpick'&&s.pick)o.s.textContent='toca la imagen'});
 for(var k in sls){var sp=SL[k],r=sls[k].r,mx=sp[1]==='evMax'?(s.evMax||12):sp[1];
  r.max=mx;if(!drag[k]&&Date.now()>(hold[k]||0))r.value=s.p[k];
  sls[k].v.textContent=(s.t&&s.t[k])?s.t[k]:s.p[k]}
 $('recb').setAttribute('aria-pressed',!!s.rec);
}
function meter(s){var m=$('mt'),on=s.audio&&s.lvl>=0;m.className=on?'':'off';if(!on)return;
 var f=Math.min(1,s.lvl/24000),n=Date.now();if(f>=peak||n-peakAt>900){peak=f;peakAt=n}
 var u=m.getElementsByTagName('u');u[0].style.height=u[1].style.height=(100-f*100)+'%'}

$('recb').onclick=function(){cmd('rec')};
function fs(){var on=!document.body.dataset.fs;if(on)document.body.dataset.fs=1;else delete document.body.dataset.fs;
 if(st)$('app').className=(st.rec?'rec':'')+(on?' fs':'')}
$('fsb').onclick=function(e){e.stopPropagation();fs()};
var dx=0,dy=0,dt=0;
view.addEventListener('pointerdown',function(e){dx=e.clientX;dy=e.clientY;dt=Date.now()});
view.addEventListener('pointerup',function(e){
 if(e.target.id==='fsb'||Math.abs(e.clientX-dx)>12||Math.abs(e.clientY-dy)>12||Date.now()-dt>500)return;
 var n=Date.now();if(n-dTap<320){dTap=0;fs();return}dTap=n;
 var r=view.getBoundingClientRect(),a=(vid.videoWidth&&vid.videoHeight&&vid.style.display!=='none')?vid.videoWidth/vid.videoHeight:((img.naturalWidth&&img.naturalHeight)?img.naturalWidth/img.naturalHeight:((st&&st.asp)||r.width/r.height)),
  w=Math.min(r.width,r.height*a),h=w/a,x0=r.left+(r.width-w)/2,y0=r.top+(r.height-h)/2,
  nx=(e.clientX-x0)/w,ny=(e.clientY-y0)/h;
 if(nx<0||nx>1||ny<0||ny>1)return;
 var g=$('ring');g.style.left=(e.clientX-r.left)+'px';g.style.top=(e.clientY-r.top)+'px';g.className='';void g.offsetWidth;g.className='go';
 cmd('tap',nx.toFixed(3)+','+ny.toFixed(3));
});
document.addEventListener('gesturestart',function(e){e.preventDefault()});
document.addEventListener('visibilitychange',function(){if(!document.hidden){if(!DEMO)connect();poll();wake()}});
window.addEventListener('pageshow',function(e){if(e.persisted&&!DEMO)connect()});
var rz;function onRz(){clearTimeout(rz);rz=setTimeout(function(){var a=document.querySelector('#tabs .on');if(a)try{a.scrollIntoView({inline:'center',block:'nearest'})}catch(e){}},250)}
window.addEventListener('resize',onRz);window.addEventListener('orientationchange',onRz);
function wake(){try{if(navigator.wakeLock)navigator.wakeLock.request('screen').catch(function(){})}catch(e){}}

/* ---- modo demo: sin teléfono (archivo suelto o ?demo=1) ---- */
function lan(h){return h==='localhost'||h.indexOf('192.168.')===0||h.indexOf('10.')===0||h.indexOf('172.')===0||h.indexOf('169.254.')===0||h.indexOf('127.')===0||h.slice(-6)==='.local'}
var DF={iso:function(v){return 'ISO '+Math.round(50*Math.pow(64,v/1000))},shut:function(v){return '1/'+Math.round(24*Math.pow(40,v/1000))},
 ev:function(v){return (v>=6?'+':'')+((v-6)/3).toFixed(1)+' EV'},wb:function(v){return Math.round(2300+v*7.7)+' K'},tint:function(v){return String(v-100)},zoom:function(v){return (1+v/250).toFixed(2)+'x'},focus:function(v){return (v/100).toFixed(1)+' D'}};
function demoCmd(p,v){var t=st;
 if(t.p[p]!==undefined){t.p[p]=+v;t.t[p]=DF[p](+v);if(p==='iso'||p==='shut')t.aeL=true}
 else if(p==='rec'){t.rec=!t.rec;if(t.rec)t.sec=0}
 else if(p==='afmode')t.af=+v;
 else if(p==='aelock')t.aeL=true;else if(p==='aeauto')t.aeL=false;
 else if(p==='wblock')t.wbL=true;else if(p==='wbauto')t.wbL=false;
 else if(p==='res')t.res=t.res==='4K'?'HD':'4K';
 else if(p==='fps')t.fps=t.fps===24?30:(t.fps===30?60:24);
 else if(typeof t[p]==='boolean')t[p]=!t[p];
 draw(t)}
function demo(){DEMO=true;online=true;link(true);
 img.src='data:image/svg+xml,'+encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1600 900"><defs><linearGradient id="g" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#2b4a6f"/><stop offset=".62" stop-color="#e9a15b"/><stop offset=".62" stop-color="#1d2a26"/><stop offset="1" stop-color="#0c1210"/></linearGradient></defs><rect width="1600" height="900" fill="url(#g)"/><circle cx="1130" cy="470" r="70" fill="#fff3d6"/><path d="M0 560 260 430 470 540 720 380 980 560 1250 440 1600 580V560Z" fill="#14202a"/><rect x="620" y="610" width="150" height="230" rx="70" fill="#080b0a"/><g stroke="#fff" stroke-opacity=".5" stroke-width="2"><path d="M533 0V900M1066 0V900M0 300H1600M0 600H1600"/></g></svg>');
 st={rec:false,tc:'00:00:00:00',res:'4K',fps:30,tl:false,audio:true,gainTxt:'no',src:'CAM',zebra:true,peak:false,grid:true,level:true,histo:false,
  guideTxt:'2.39:1',timerTxt:'sin temporizador',af:0,evMax:12,lvl:9000,batt:76,storeTxt:'Interna',freeTxt:'41 min',battTxt:'2 h 10 min',blkTxt:'10 min',
  asp:1.7778,aeL:false,wbL:true,pick:false,sec:0,p:{iso:380,shut:520,ev:6,wb:470,tint:100,focus:300,zoom:0},
  t:{iso:'ISO 400',shut:'1/60',ev:'+0.0 EV',wb:'5600 K',tint:'0',focus:'3.0 D',zoom:'1.00x'}};
 draw(st);
 setInterval(function(){if(st.rec){st.sec++;var s=st.sec;function z(n){return (n<10?'0':'')+n}st.tc='00:'+z(Math.floor(s/60)%60)+':'+z(s%60)+':00'}
  st.lvl=5000+Math.random()*(st.rec?15000:9000);draw(st)},1000)}

build();wake();
var q=location.search.indexOf('demo')>=0;
if(q||location.protocol==='file:'||!lan(location.hostname))demo();
else{poll();setInterval(poll,700)}
</script></body></html>
""";
}
