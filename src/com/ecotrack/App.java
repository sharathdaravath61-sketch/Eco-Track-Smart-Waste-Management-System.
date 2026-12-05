package com.ecotrack;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Executors;

/**
 * Eco-Track - Smart Waste Management Monitoring System.
 * Run:  javac -d out src/com/ecotrack/*.java && java -cp out com.ecotrack.App
 * Then open http://localhost:8080
 */
public class App {
    static final Store store = new Store();
    static Path publicDir = Paths.get("public");

    public static void main(String[] args) throws Exception {
        int port = 8080;
        if (args.length > 0 && !args[0].isBlank()) {
            try {
                port = Integer.parseInt(args[0].trim());
            } catch (NumberFormatException e) {
                System.err.println("Invalid port '" + args[0] + "', expected integer (e.g. 8080)");
                System.exit(1);
            }
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.createContext("/api/", App::api);
        server.createContext("/", App::staticFile);
        server.start();
        System.out.println("Eco-Track running at  http://localhost:" + port + "   (Ctrl+C to stop)");
    }

    static void api(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod();
            String rawPath = ex.getRequestURI().getPath();
            String sub = rawPath.length() > 5 ? rawPath.substring(5) : "";
            if (sub.endsWith("/")) sub = sub.substring(0, sub.length() - 1);
            if (sub.isEmpty()) throw new NoSuchElementException("Unknown endpoint");
            String[] p = sub.split("/");
            Map<String, String> f = form(ex);
            Object out;

            switch (p[0]) {
                case "bins" -> {
                    if (p.length == 1) {
                        if (method.equals("GET")) out = store.bins();
                        else if (method.equals("POST")) {
                            require(f, "name", "area", "type");
                            double rate = f.containsKey("rate") && !f.get("rate").isBlank()
                                    ? num(f.get("rate"), 0.6)
                                    : 0.3 + Math.random() * 0.9;
                            out = store.addBin(f.get("name"), f.get("area"), f.get("type"),
                                    num(f.get("x"), 50), num(f.get("y"), 50), num(f.get("fill"), 0), rate);
                        } else throw new MethodNotAllowedException(method);
                    } else if (p.length == 2) {
                        int id = parseId(p[1]);
                        if (method.equals("GET")) out = store.bin(id);
                        else if (method.equals("DELETE")) out = store.deleteBin(id);
                        else throw new MethodNotAllowedException(method);
                    } else if (p.length == 3) {
                        if (!method.equals("POST")) throw new MethodNotAllowedException(method);
                        int id = parseId(p[1]);
                        switch (p[2]) {
                            case "collect" -> {
                                String t = f.get("truckId");
                                out = store.collect(id, t == null || t.isBlank() ? null : parseId(t));
                            }
                            case "sensor" -> {
                                require(f, "level");
                                out = store.sensorReading(id, num(f.get("level"), 0));
                            }
                            case "recharge" -> out = store.rechargeBin(id);
                            default -> throw new NoSuchElementException("Unknown endpoint");
                        }
                    } else throw new NoSuchElementException("Unknown endpoint");
                }
                case "trucks" -> {
                    if (p.length == 1) {
                        if (method.equals("GET")) out = store.trucks();
                        else if (method.equals("POST")) {
                            require(f, "name", "driver");
                            out = store.addTruck(f.get("name"), f.get("driver"));
                        } else throw new MethodNotAllowedException(method);
                    } else if (p.length == 2) {
                        int id = parseId(p[1]);
                        if (method.equals("DELETE")) out = store.deleteTruck(id);
                        else throw new MethodNotAllowedException(method);
                    } else if (p.length == 3 && p[2].equals("status")) {
                        if (!method.equals("POST")) throw new MethodNotAllowedException(method);
                        require(f, "status");
                        out = store.setTruckStatus(parseId(p[1]), f.get("status"));
                    } else throw new NoSuchElementException("Unknown endpoint");
                }
                case "route" -> {
                    if (p.length == 1) {
                        if (!method.equals("GET")) throw new MethodNotAllowedException(method);
                        out = store.route();
                    } else if (p.length == 2 && p[1].equals("dispatch")) {
                        if (!method.equals("POST")) throw new MethodNotAllowedException(method);
                        require(f, "truckId");
                        out = store.dispatch(parseId(f.get("truckId")));
                    } else throw new NoSuchElementException("Unknown endpoint");
                }
                case "analytics" -> {
                    if (p.length != 1) throw new NoSuchElementException("Unknown endpoint");
                    if (!method.equals("GET")) throw new MethodNotAllowedException(method);
                    out = store.analytics();
                }
                case "sim" -> {
                    if (p.length != 1) throw new NoSuchElementException("Unknown endpoint");
                    if (!method.equals("POST")) throw new MethodNotAllowedException(method);
                    require(f, "paused");
                    out = store.setSimulationPaused(Boolean.parseBoolean(f.get("paused")));
                }
                case "reset" -> {
                    if (p.length != 1) throw new NoSuchElementException("Unknown endpoint");
                    if (!method.equals("POST")) throw new MethodNotAllowedException(method);
                    out = store.reset();
                }
                default -> throw new NoSuchElementException("Unknown endpoint");
            }
            send(ex, 200, "application/json", Json.write(out));
        } catch (MethodNotAllowedException e) {
            error(ex, 405, e.getMessage());
        } catch (NoSuchElementException e) {
            error(ex, 404, e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            error(ex, 400, e.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            error(ex, 500, "Server error");
        }
    }

    static void staticFile(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.equals("/")) path = "/index.html";
        Path root = publicDir.toAbsolutePath().normalize();
        Path file = root.resolve(path.substring(1)).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) {
            send(ex, 404, "text/plain", "Not found");
            return;
        }
        String n = file.getFileName().toString();
        String type = n.endsWith(".html") ? "text/html"
                : n.endsWith(".css") ? "text/css"
                : n.endsWith(".js") ? "application/javascript"
                : n.endsWith(".svg") ? "image/svg+xml"
                : "application/octet-stream";
        send(ex, 200, type + "; charset=utf-8", Files.readAllBytes(file));
    }

    static Map<String, String> form(HttpExchange ex) throws IOException {
        Map<String, String> m = new HashMap<>();
        String q = ex.getRequestURI().getRawQuery();
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        for (String s : new String[]{q == null ? "" : q, body}) {
            for (String kv : s.split("&")) {
                if (kv.isEmpty()) continue;
                String[] a = kv.split("=", 2);
                m.put(URLDecoder.decode(a[0], StandardCharsets.UTF_8),
                      a.length > 1 ? URLDecoder.decode(a[1], StandardCharsets.UTF_8).trim() : "");
            }
        }
        return m;
    }

    static int parseId(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid id: " + s);
        }
    }

    static void require(Map<String, String> f, String... keys) {
        for (String k : keys) {
            if (f.getOrDefault(k, "").isBlank()) throw new IllegalArgumentException("Missing field: " + k);
        }
    }

    static double num(String s, double def) {
        if (s == null || s.isBlank()) return def;
        try {
            double v = Double.parseDouble(s.trim());
            if (!Double.isFinite(v)) throw new IllegalArgumentException("Invalid number: " + s);
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid number: " + s);
        }
    }

    static void error(HttpExchange ex, int code, String msg) throws IOException {
        send(ex, code, "application/json", Json.write(Map.of("error", String.valueOf(msg))));
    }

    static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        send(ex, code, type + "; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    static void send(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }

    private static final class MethodNotAllowedException extends RuntimeException {
        MethodNotAllowedException(String method) { super("Method not allowed: " + method); }
    }
}
