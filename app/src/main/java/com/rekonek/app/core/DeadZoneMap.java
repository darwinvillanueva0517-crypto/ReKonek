package com.rekonek.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Natututunang mapa ng mga lugar na laging nawawalan ng signal (hal. bundok).
 * Bawat zone ay isang GPS point na may bilang kung ilang beses doon nawala ang signal.
 */
public final class DeadZoneMap {
    /** Pagsasamahin ang mga point na ganito kalapit (metro). */
    public static final double MERGE_RADIUS_M = 300;
    /** Itinuturing na "nasa loob" ng zone kapag ganito kalapit (metro). */
    public static final double ENTER_RADIUS_M = 400;
    /** Itinuturing na "nakalabas na" kapag lampas dito (metro) — may hysteresis. */
    public static final double EXIT_RADIUS_M = 550;
    private static final int MAX_ZONES = 50;

    public static final class Zone {
        public double lat;
        public double lng;
        public int hits;

        Zone(double lat, double lng, int hits) {
            this.lat = lat;
            this.lng = lng;
            this.hits = hits;
        }
    }

    private final List<Zone> zones = new ArrayList<>();

    public List<Zone> zones() {
        return zones;
    }

    public int size() {
        return zones.size();
    }

    /** Itala na nawala ang signal sa lokasyong ito. */
    public void learn(double lat, double lng) {
        Zone nearest = null;
        double best = Double.MAX_VALUE;
        for (Zone z : zones) {
            double d = distanceMeters(lat, lng, z.lat, z.lng);
            if (d < best) {
                best = d;
                nearest = z;
            }
        }
        if (nearest != null && best <= MERGE_RADIUS_M) {
            // Weighted average para gumalaw nang kaunti papunta sa bagong point
            int w = nearest.hits;
            nearest.lat = (nearest.lat * w + lat) / (w + 1);
            nearest.lng = (nearest.lng * w + lng) / (w + 1);
            nearest.hits = w + 1;
            return;
        }
        if (zones.size() >= MAX_ZONES) {
            // Alisin ang pinakamahina
            Zone weakest = zones.get(0);
            for (Zone z : zones) {
                if (z.hits < weakest.hits) {
                    weakest = z;
                }
            }
            zones.remove(weakest);
        }
        zones.add(new Zone(lat, lng, 1));
    }

    /** Pinakamalapit na distansya (metro) sa kahit anong zone, o MAX_VALUE kung wala. */
    public double nearestDistance(double lat, double lng) {
        double best = Double.MAX_VALUE;
        for (Zone z : zones) {
            best = Math.min(best, distanceMeters(lat, lng, z.lat, z.lng));
        }
        return best;
    }

    /**
     * Kalkulahin ang bagong "nasa loob" na estado, may hysteresis para hindi
     * pabago-bago kapag nasa gilid ng zone.
     */
    public boolean isInside(double lat, double lng, boolean currentlyInside) {
        double d = nearestDistance(lat, lng);
        return currentlyInside ? d <= EXIT_RADIUS_M : d <= ENTER_RADIUS_M;
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        for (Zone z : zones) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(String.format(Locale.US, "%.6f,%.6f,%d", z.lat, z.lng, z.hits));
        }
        return sb.toString();
    }

    public static DeadZoneMap parse(String raw) {
        DeadZoneMap map = new DeadZoneMap();
        if (raw == null || raw.trim().isEmpty()) {
            return map;
        }
        for (String part : raw.split(";")) {
            String[] f = part.split(",");
            if (f.length != 3) {
                continue;
            }
            try {
                map.zones.add(new Zone(
                        Double.parseDouble(f[0]),
                        Double.parseDouble(f[1]),
                        Integer.parseInt(f[2])
                ));
            } catch (NumberFormatException ignored) {
                // Laktawan ang sirang entry
            }
        }
        return map;
    }

    public static double distanceMeters(double lat1, double lng1, double lat2, double lng2) {
        double r = 6_371_000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
