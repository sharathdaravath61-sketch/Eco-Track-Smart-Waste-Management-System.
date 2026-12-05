package com.ecotrack;

import java.util.*;

/** Domain classes for Eco-Track. */
public final class Models {
    private Models() {}

    public static final double COLLECT_AT = 70;   // % fill that triggers collection
    public static final double OVERFLOW_AT = 90;  // % fill that raises an overflow alert
    public static final int LOW_BATTERY_AT = 20;  // % battery that raises a low-battery warning

    public static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    /** A waste bin fitted with an IoT fill-level sensor. */
    public static class Bin implements Json.Model {
        public final int id;
        public final String name, area, type;
        public final double x, y;                  // position on city map (0-100)
        public double fill;                        // sensor reading, 0-100 %
        public double ratePerTick;                 // simulated fill speed
        public int battery = 100;                  // sensor battery %
        public long lastReading = System.currentTimeMillis();
        public long lastCollected = 0;
        public final LinkedList<Double> history = new LinkedList<>();

        public Bin(int id, String name, String area, String type, double x, double y, double fill, double rate) {
            this.id = id;
            this.name = name;
            this.area = area;
            this.type = type;
            this.x = clamp(x, 0, 100);
            this.y = clamp(y, 0, 100);
            this.fill = clamp(fill, 0, 100);
            this.ratePerTick = Math.max(0, rate);
            history.add(Math.round(this.fill * 10) / 10.0);
        }

        public String state() {
            return fill >= OVERFLOW_AT ? "OVERFLOW"
                 : fill >= COLLECT_AT  ? "NEEDS_COLLECTION"
                 : fill >= 40          ? "FILLING"
                 : "OK";
        }

        public void reading(double level) {
            fill = clamp(level, 0, 100);
            lastReading = System.currentTimeMillis();
            double rounded = Math.round(fill * 10) / 10.0;
            // Avoid overwriting the climb curve with repeated 100.0 readings once full.
            if (history.isEmpty() || !(rounded == 100.0 && history.getLast() == 100.0)) {
                history.add(rounded);
                if (history.size() > 30) history.removeFirst();
            }
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("name", name);
            m.put("area", area);
            m.put("type", type);
            m.put("x", x);
            m.put("y", y);
            m.put("fill", Math.round(fill * 10) / 10.0);
            m.put("state", state());
            m.put("battery", battery);
            m.put("lowBattery", battery <= LOW_BATTERY_AT);
            m.put("lastReading", lastReading);
            m.put("lastCollected", lastCollected);
            m.put("ratePerTick", Math.round(ratePerTick * 100) / 100.0);
            // AI-style prediction: minutes until full at the current fill rate (1 tick = 3 s)
            m.put("minutesToFull", ratePerTick <= 0 ? -1 : Math.round((100 - fill) / ratePerTick * 3 / 60.0 * 10) / 10.0);
            m.put("history", history);
            return m;
        }
    }

    public static class Truck implements Json.Model {
        public final int id;
        public final String name, driver;
        public String status = "IDLE";             // IDLE, EN_ROUTE, MAINTENANCE
        public int binsCollected = 0;
        public double kmDriven = 0;
        public long dispatchedUntil = 0;

        public Truck(int id, String name, String driver) {
            this.id = id;
            this.name = name;
            this.driver = driver;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("name", name);
            m.put("driver", driver);
            m.put("status", status);
            m.put("binsCollected", binsCollected);
            m.put("kmDriven", Math.round(kmDriven * 10) / 10.0);
            return m;
        }
    }
}
