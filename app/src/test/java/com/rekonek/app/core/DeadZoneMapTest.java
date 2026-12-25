package com.rekonek.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DeadZoneMapTest {
    // ~0.001 deg latitude ≈ 111 m
    private static final double LAT = 14.5000;
    private static final double LNG = 121.0000;

    @Test
    public void nearbyLossesMergeIntoOneZone() {
        DeadZoneMap map = new DeadZoneMap();
        map.learn(LAT, LNG);
        map.learn(LAT + 0.001, LNG); // ~111 m away
        assertEquals(1, map.size());
        assertEquals(2, map.zones().get(0).hits);
    }

    @Test
    public void farLossesCreateSeparateZones() {
        DeadZoneMap map = new DeadZoneMap();
        map.learn(LAT, LNG);
        map.learn(LAT + 0.01, LNG); // ~1.1 km away
        assertEquals(2, map.size());
    }

    @Test
    public void insideUsesHysteresis() {
        DeadZoneMap map = new DeadZoneMap();
        map.learn(LAT, LNG);
        double at450m = LAT + 0.00405;
        assertFalse(map.isInside(at450m, LNG, false)); // hindi pa papasok
        assertTrue(map.isInside(at450m, LNG, true));   // hindi pa lalabas
        assertFalse(map.isInside(LAT + 0.006, LNG, true)); // ~666 m: labas na
    }

    @Test
    public void serializeRoundTrip() {
        DeadZoneMap map = new DeadZoneMap();
        map.learn(LAT, LNG);
        map.learn(LAT + 0.02, LNG + 0.02);
        DeadZoneMap copy = DeadZoneMap.parse(map.serialize());
        assertEquals(2, copy.size());
        assertEquals(LAT, copy.zones().get(0).lat, 1e-5);
    }

    @Test
    public void emptyMapIsNeverInside() {
        DeadZoneMap map = DeadZoneMap.parse("");
        assertFalse(map.isInside(LAT, LNG, false));
    }
}
