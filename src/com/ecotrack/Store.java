package com.ecotrack;

import com.ecotrack.Models.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Persistent in-memory store + IoT sensor simulation + route optimiser + analytics. */
public class Store {
    public static final double KM_PER_UNIT = 0.1;     // 1 map unit = 100 m
    public static final double LITRES_PER_KM = 0.35;  // truck fuel use
    public static final double KG_CO2_PER_LITRE = 2.68;
    public static final double[] DEPOT = {50, 92};

    private static final Path STATE_FILE = Paths.get("data", "state.json");

    private final Map<Integer, Bin> bins = new LinkedHashMap<>();
    private final Map<Integer, Truck> trucks = new LinkedHashMap<>();
    private final List<Map<String, Object>> log = new ArrayList<>();
    private final AtomicInteger binSeq = new AtomicInteger(), truckSeq = new AtomicInteger();
    private final Random rnd = new Random();
    private int totalCollections = 0;
    private double kmSaved = 0, kmDriven = 0;
    private boolean simPaused = false;
    private int tickCount = 0;

    public Store() {
        if (!loadState()) {
            seedDemo();
            saveState();
        }
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ecotrack-sim");
            t.setDaemon(true);
            return t;
        }).scheduleAtFixedRate(this::tick, 3, 3, TimeUnit.SECONDS);
    }

    private void seedDemo() {
        bins.clear();
        trucks.clear();
        log.clear();
        binSeq.set(0);
        truckSeq.set(0);
        totalCollections = 0;
        kmSaved = 0;
        kmDriven = 0;

        String[][] seed = {
            {"Market Square", "Central", "General"}, {"Bus Stand", "Central", "General"},
            {"City Park", "North", "Recyclable"}, {"Lake View", "North", "Organic"},
            {"Hospital Road", "East", "General"}, {"Tech Park Gate", "East", "Recyclable"},
            {"Old Town", "West", "General"}, {"Temple Street", "West", "Organic"},
            {"Railway Station", "South", "General"}, {"School Zone", "South", "Recyclable"},
            {"Mall Entrance", "Central", "Recyclable"}, {"Riverside", "South", "Organic"}};
        double[][] pos = {{48,45},{55,52},{30,18},{68,15},{82,38},{85,60},{15,45},{20,68},{45,75},{65,78},{40,35},{75,82}};
        for (int i = 0; i < seed.length; i++) {
            addBinInternal(seed[i][0], seed[i][1], seed[i][2], pos[i][0], pos[i][1], rnd.nextInt(85), 0.3 + rnd.nextDouble() * 0.9);
        }
        addTruckInternal("Truck TS-01", "Ramesh");
        addTruckInternal("Truck TS-02", "Suresh");
    }

    /** Simulated IoT sensors transmitting new readings every 3 seconds. */
    private synchronized void tick() {
        long now = System.currentTimeMillis();
        for (Truck t : trucks.values()) {
            if ("EN_ROUTE".equals(t.status) && now >= t.dispatchedUntil) {
                t.status = "IDLE";
            }
        }
        if (simPaused) return;

        for (Bin b : bins.values()) {
            b.reading(b.fill + b.ratePerTick * (0.5 + rnd.nextDouble()));
            if (rnd.nextInt(60) == 0 && b.battery > 5) b.battery--;
        }
        tickCount++;
        if (tickCount % 5 == 0) saveState();
    }

    public synchronized Map<String, Object> reset() {
        seedDemo();
        addLog("System reset to initial demo state");
        saveState();
        return Map.of("reset", true);
    }

    public synchronized Map<String, Object> setSimulationPaused(boolean paused) {
        this.simPaused = paused;
        addLog(paused ? "IoT sensor simulation paused" : "IoT sensor simulation resumed");
        saveState();
        return Map.of("simPaused", simPaused);
    }

    // ---------- bins ----------
    private Bin addBinInternal(String name, String area, String type, double x, double y, double fill, double rate) {
        Bin b = new Bin(binSeq.incrementAndGet(), name, area, type, x, y, fill, rate);
        bins.put(b.id, b);
        return b;
    }

    public synchronized Bin addBin(String name, String area, String type, double x, double y, double fill, double rate) {
        Bin b = addBinInternal(name.trim(), area.trim(), type.trim(), x, y, fill, rate);
        addLog("Bin '" + b.name + "' installed in " + b.area);
        saveState();
        return b;
    }

    public synchronized List<Bin> bins() { return new ArrayList<>(bins.values()); }

    public synchronized Bin bin(int id) {
        Bin b = bins.get(id);
        if (b == null) throw new NoSuchElementException("Bin not found");
        return b;
    }

    public synchronized Map<String, Object> deleteBin(int id) {
        Bin b = bins.remove(id);
        if (b == null) throw new NoSuchElementException("Bin not found");
        addLog("Bin '" + b.name + "' removed");
        saveState();
        return Map.of("deleted", id);
    }

    public synchronized Bin sensorReading(int id, double level) {
        if (!Double.isFinite(level)) throw new IllegalArgumentException("Invalid fill level");
        Bin b = bin(id);
        b.reading(level);
        saveState();
        return b;
    }

    public synchronized Bin rechargeBin(int id) {
        Bin b = bin(id);
        b.battery = 100;
        addLog("Sensor battery recharged for '" + b.name + "'");
        saveState();
        return b;
    }

    public synchronized Bin collect(int id, Integer truckId) {
        Bin b = bin(id);
        Truck t = null;
        if (truckId != null) {
            t = trucks.get(truckId);
            if (t == null) throw new NoSuchElementException("Truck not found");
            if ("MAINTENANCE".equals(t.status)) {
                throw new IllegalStateException(t.name + " is currently in maintenance");
            }
        }
        if (b.fill < 1) throw new IllegalStateException("Bin is already empty");
        b.reading(0);
        b.lastCollected = System.currentTimeMillis();
        totalCollections++;
        if (t != null) t.binsCollected++;
        addLog("Bin '" + b.name + "' emptied" + (t != null ? " by " + t.name : ""));
        saveState();
        return b;
    }

    // ---------- trucks ----------
    private Truck addTruckInternal(String name, String driver) {
        Truck t = new Truck(truckSeq.incrementAndGet(), name, driver);
        trucks.put(t.id, t);
        return t;
    }

    public synchronized Truck addTruck(String name, String driver) {
        Truck t = addTruckInternal(name.trim(), driver.trim());
        addLog(t.name + " (driver: " + t.driver + ") added to fleet");
        saveState();
        return t;
    }

    public synchronized List<Truck> trucks() {
        long now = System.currentTimeMillis();
        for (Truck t : trucks.values()) {
            if ("EN_ROUTE".equals(t.status) && now >= t.dispatchedUntil) {
                t.status = "IDLE";
            }
        }
        return new ArrayList<>(trucks.values());
    }

    public synchronized Map<String, Object> deleteTruck(int id) {
        Truck t = trucks.remove(id);
        if (t == null) throw new NoSuchElementException("Truck not found");
        addLog(t.name + " removed from fleet");
        saveState();
        return Map.of("deleted", id);
    }

    public synchronized Truck setTruckStatus(int id, String status) {
        Truck t = trucks.get(id);
        if (t == null) throw new NoSuchElementException("Truck not found");
        String norm = status.trim().toUpperCase(Locale.ROOT);
        if (!norm.equals("IDLE") && !norm.equals("MAINTENANCE")) {
            throw new IllegalArgumentException("Status must be IDLE or MAINTENANCE");
        }
        t.status = norm;
        t.dispatchedUntil = 0;
        addLog(t.name + " status set to " + norm);
        saveState();
        return t;
    }

    // ---------- route optimisation (nearest neighbour from depot) ----------
    private static double dist(double[] a, double[] b) { return Math.hypot(a[0] - b[0], a[1] - b[1]) * KM_PER_UNIT; }

    private double routeKm(List<Bin> order) {
        if (order.isEmpty()) return 0;
        double km = 0;
        double[] cur = DEPOT;
        for (Bin b : order) {
            double[] p = {b.x, b.y};
            km += dist(cur, p);
            cur = p;
        }
        return km + dist(cur, DEPOT);
    }

    private List<Bin> optimise(List<Bin> targets) {
        List<Bin> left = new ArrayList<>(targets), order = new ArrayList<>();
        double[] cur = DEPOT;
        while (!left.isEmpty()) {
            Bin best = null;
            double bd = Double.MAX_VALUE;
            for (Bin b : left) {
                double d = dist(cur, new double[]{b.x, b.y});
                if (d < bd) { bd = d; best = b; }
            }
            order.add(best);
            left.remove(best);
            cur = new double[]{best.x, best.y};
        }
        return order;
    }

    public synchronized Map<String, Object> route() {
        List<Bin> due = new ArrayList<>();
        for (Bin b : bins.values()) if (b.fill >= Models.COLLECT_AT) due.add(b);
        List<Bin> opt = optimise(due);
        double optKm = due.isEmpty() ? 0 : routeKm(opt);
        double naiveKm = routeKm(new ArrayList<>(bins.values()));   // traditional: visit every bin in fixed order
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("depot", DEPOT);
        m.put("stops", opt);
        m.put("optimisedKm", Math.round(optKm * 10) / 10.0);
        m.put("traditionalKm", Math.round(naiveKm * 10) / 10.0);
        m.put("kmSaved", Math.max(0, Math.round((naiveKm - optKm) * 10) / 10.0));
        m.put("binsSkipped", bins.size() - due.size());
        return m;
    }

    public synchronized Map<String, Object> dispatch(int truckId) {
        Truck t = trucks.get(truckId);
        if (t == null) throw new NoSuchElementException("Truck not found");
        if ("MAINTENANCE".equals(t.status)) {
            throw new IllegalStateException(t.name + " is currently in maintenance");
        }
        List<Bin> due = new ArrayList<>();
        for (Bin b : bins.values()) if (b.fill >= Models.COLLECT_AT) due.add(b);
        if (due.isEmpty()) throw new IllegalStateException("No bins need collection right now");
        List<Bin> opt = optimise(due);
        double km = routeKm(opt), naive = routeKm(new ArrayList<>(bins.values()));
        double saved = Math.max(0, naive - km);
        long now = System.currentTimeMillis();
        for (Bin b : opt) {
            b.reading(0);
            b.lastCollected = now;
            totalCollections++;
        }
        t.binsCollected += opt.size();
        t.kmDriven += km;
        t.status = "EN_ROUTE";
        t.dispatchedUntil = now + 6000;
        kmDriven += km;
        kmSaved += saved;
        addLog(t.name + " collected " + opt.size() + " bins over " + String.format(Locale.ROOT, "%.1f", km)
                + " km (saved " + String.format(Locale.ROOT, "%.1f", saved) + " km vs. collecting everything)");
        saveState();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("collected", opt.size());
        m.put("km", Math.round(km * 10) / 10.0);
        m.put("savedKm", Math.round(saved * 10) / 10.0);
        m.put("truck", t.name);
        return m;
    }

    private void addLog(String msg) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("time", System.currentTimeMillis());
        e.put("message", msg);
        log.add(0, e);
        if (log.size() > 50) log.remove(log.size() - 1);
    }

    // ---------- analytics ----------
    public synchronized Map<String, Object> analytics() {
        int overflow = 0, due = 0, lowBattery = 0;
        double sum = 0;
        Map<String, double[]> byArea = new TreeMap<>();
        for (Bin b : bins.values()) {
            sum += b.fill;
            if (b.fill >= Models.OVERFLOW_AT) overflow++;
            if (b.fill >= Models.COLLECT_AT) due++;
            if (b.battery <= Models.LOW_BATTERY_AT) lowBattery++;
            double[] a = byArea.computeIfAbsent(b.area, k -> new double[2]);
            a[0] += b.fill;
            a[1]++;
        }
        Map<String, Object> areaAvg = new LinkedHashMap<>();
        byArea.forEach((k, v) -> areaAvg.put(k, Math.round(v[0] / v[1])));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bins", bins.size());
        m.put("needCollection", due);
        m.put("overflow", overflow);
        m.put("lowBattery", lowBattery);
        m.put("avgFill", bins.isEmpty() ? 0 : Math.round(sum / bins.size()));
        m.put("totalCollections", totalCollections);
        m.put("kmDriven", Math.round(kmDriven * 10) / 10.0);
        m.put("kmSaved", Math.round(kmSaved * 10) / 10.0);
        m.put("fuelSavedL", Math.round(kmSaved * LITRES_PER_KM * 10) / 10.0);
        m.put("co2SavedKg", Math.round(kmSaved * LITRES_PER_KM * KG_CO2_PER_LITRE * 10) / 10.0);
        m.put("simPaused", simPaused);
        m.put("areaAvg", areaAvg);
        m.put("log", log);
        return m;
    }

    // ---------- JSON persistence ----------
    private synchronized void saveState() {
        try {
            if (STATE_FILE.getParent() != null) Files.createDirectories(STATE_FILE.getParent());
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("binSeq", binSeq.get());
            state.put("truckSeq", truckSeq.get());
            state.put("totalCollections", totalCollections);
            state.put("kmSaved", kmSaved);
            state.put("kmDriven", kmDriven);
            state.put("simPaused", simPaused);

            List<Map<String, Object>> binList = new ArrayList<>();
            for (Bin b : bins.values()) {
                Map<String, Object> bm = new LinkedHashMap<>();
                bm.put("id", b.id);
                bm.put("name", b.name);
                bm.put("area", b.area);
                bm.put("type", b.type);
                bm.put("x", b.x);
                bm.put("y", b.y);
                bm.put("fill", b.fill);
                bm.put("ratePerTick", b.ratePerTick);
                bm.put("battery", b.battery);
                bm.put("lastReading", b.lastReading);
                bm.put("lastCollected", b.lastCollected);
                bm.put("history", b.history);
                binList.add(bm);
            }
            state.put("bins", binList);

            List<Map<String, Object>> truckList = new ArrayList<>();
            for (Truck t : trucks.values()) {
                Map<String, Object> tm = new LinkedHashMap<>();
                tm.put("id", t.id);
                tm.put("name", t.name);
                tm.put("driver", t.driver);
                tm.put("status", "EN_ROUTE".equals(t.status) ? "IDLE" : t.status);
                tm.put("binsCollected", t.binsCollected);
                tm.put("kmDriven", t.kmDriven);
                truckList.add(tm);
            }
            state.put("trucks", truckList);
            state.put("log", log);

            Files.writeString(STATE_FILE, Json.write(state), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // Persistence failure should not break in-memory operation.
        }
    }

    @SuppressWarnings("unchecked")
    private boolean loadState() {
        if (!Files.isRegularFile(STATE_FILE)) return false;
        try {
            Object parsed = Json.parse(Files.readString(STATE_FILE, StandardCharsets.UTF_8));
            if (!(parsed instanceof Map<?, ?> raw)) return false;
            Map<String, Object> state = (Map<String, Object>) raw;

            bins.clear();
            trucks.clear();
            log.clear();

            totalCollections = numVal(state.get("totalCollections"), 0).intValue();
            kmSaved = numVal(state.get("kmSaved"), 0).doubleValue();
            kmDriven = numVal(state.get("kmDriven"), 0).doubleValue();
            simPaused = Boolean.TRUE.equals(state.get("simPaused"));

            int maxBinId = 0;
            Object rawBins = state.get("bins");
            if (rawBins instanceof List<?> list) {
                for (Object item : list) {
                    if (!(item instanceof Map<?, ?> bm)) continue;
                    int id = numVal(bm.get("id"), 0).intValue();
                    if (id <= 0) continue;
                    maxBinId = Math.max(maxBinId, id);
                    Bin b = new Bin(
                            id,
                            String.valueOf(bm.get("name")),
                            String.valueOf(bm.get("area")),
                            String.valueOf(bm.get("type")),
                            numVal(bm.get("x"), 50).doubleValue(),
                            numVal(bm.get("y"), 50).doubleValue(),
                            numVal(bm.get("fill"), 0).doubleValue(),
                            numVal(bm.get("ratePerTick"), 0.5).doubleValue()
                    );
                    b.battery = (int) Models.clamp(numVal(bm.get("battery"), 100).doubleValue(), 0, 100);
                    b.lastReading = numVal(bm.get("lastReading"), System.currentTimeMillis()).longValue();
                    b.lastCollected = numVal(bm.get("lastCollected"), 0).longValue();
                    if (bm.get("history") instanceof List<?> hist && !hist.isEmpty()) {
                        b.history.clear();
                        for (Object h : hist) {
                            if (h instanceof Number hn) b.history.add(hn.doubleValue());
                        }
                        if (b.history.isEmpty()) b.history.add(Math.round(b.fill * 10) / 10.0);
                    }
                    bins.put(b.id, b);
                }
            }
            binSeq.set(Math.max(maxBinId, numVal(state.get("binSeq"), 0).intValue()));

            int maxTruckId = 0;
            Object rawTrucks = state.get("trucks");
            if (rawTrucks instanceof List<?> list) {
                for (Object item : list) {
                    if (!(item instanceof Map<?, ?> tm)) continue;
                    int id = numVal(tm.get("id"), 0).intValue();
                    if (id <= 0) continue;
                    maxTruckId = Math.max(maxTruckId, id);
                    Truck t = new Truck(id, String.valueOf(tm.get("name")), String.valueOf(tm.get("driver")));
                    String st = String.valueOf(tm.get("status"));
                    t.status = "MAINTENANCE".equals(st) ? "MAINTENANCE" : "IDLE";
                    t.binsCollected = numVal(tm.get("binsCollected"), 0).intValue();
                    t.kmDriven = numVal(tm.get("kmDriven"), 0).doubleValue();
                    trucks.put(t.id, t);
                }
            }
            truckSeq.set(Math.max(maxTruckId, numVal(state.get("truckSeq"), 0).intValue()));

            Object rawLog = state.get("log");
            if (rawLog instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> lm) {
                        Map<String, Object> entry = new LinkedHashMap<>();
                        entry.put("time", numVal(lm.get("time"), System.currentTimeMillis()).longValue());
                        entry.put("message", String.valueOf(lm.get("message")));
                        log.add(entry);
                    }
                }
            }
            return !bins.isEmpty() || !trucks.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private static Number numVal(Object o, double def) {
        return (o instanceof Number n) ? n : Double.valueOf(def);
    }
}
