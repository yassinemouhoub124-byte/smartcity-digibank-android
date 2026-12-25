package com.example.smartcitydigibank;

import android.location.Location;

enum CityCommand {
    UNLOCK_CHARGER("CHARGER-01", "RESIDENT", "normal"),
    EMERGENCY_OVERRIDE("GATE-01", "RESPONDER", "emergency"),
    TOGGLE_STREETLIGHT("STREETLIGHT-01", "RESPONDER", "emergency");

    static final double SITE_LATITUDE = 39.9334;
    static final double SITE_LONGITUDE = 32.8597;
    static final int GEOFENCE_METERS = 150;
    final String asset;
    final String role;
    final String priority;

    CityCommand(String asset, String role, String priority) {
        this.asset = asset;
        this.role = role;
        this.priority = priority;
    }

    static final class Fix {
        final int lat;
        final int lon;
        final int accuracy;
        final long time;

        Fix(Location location) {
            lat = (int) Math.round(location.getLatitude() * 1_000_000);
            lon = (int) Math.round(location.getLongitude() * 1_000_000);
            accuracy = location.hasAccuracy() ? (int) Math.ceil(location.getAccuracy()) : 101;
            time = location.getTime();
        }

        boolean nearSite(long now) {
            float[] distance = new float[1];
            Location.distanceBetween(lat / 1e6, lon / 1e6, SITE_LATITUDE, SITE_LONGITUDE, distance);
            return accuracy <= 100 && time <= now + 5000 && now - time <= 60_000 &&
                    distance[0] <= GEOFENCE_METERS;
        }
    }
}
