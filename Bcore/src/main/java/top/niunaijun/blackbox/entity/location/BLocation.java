package top.niunaijun.blackbox.entity.location;

import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SystemClock;

import java.util.Random;


public class BLocation implements Parcelable {

    private double mLatitude = 0.0;
    private double mLongitude = 0.0;
    private double mAltitude = 0.0f;
    private float mSpeed = 0.0f;
    private float mBearing = 0.0f;
    private float mAccuracy = 0.0f;

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeDouble(this.mLatitude);
        dest.writeDouble(this.mLongitude);
        dest.writeDouble(this.mAltitude);
        dest.writeFloat(this.mSpeed);
        dest.writeFloat(this.mBearing);
        dest.writeFloat(this.mAccuracy);
    }

    public double getLatitude() {
        return mLatitude;
    }

    public double getLongitude() {
        return mLongitude;
    }

    public BLocation() {
    }

    public BLocation(double latitude, double mLongitude) {
        this.mLatitude = latitude;
        this.mLongitude = mLongitude;
    }

    public BLocation(Parcel in) {
        // Same order as writeToParcel
        this.mLatitude = in.readDouble();
        this.mLongitude = in.readDouble();
        this.mAltitude = in.readDouble();
        this.mSpeed = in.readFloat();
        this.mBearing = in.readFloat();
        this.mAccuracy = in.readFloat();
    }

    public boolean isEmpty() {
        return mLatitude == 0 && mLongitude == 0;
    }

    public static final Parcelable.Creator<BLocation> CREATOR = new Parcelable.Creator<BLocation>() {
        @Override
        public BLocation createFromParcel(Parcel source) {
            return new BLocation(source);
        }

        @Override
        public BLocation[] newArray(int size) {
            return new BLocation[size];
        }
    };

    @Override
    public String toString() {
        return "BLocation{" +
                "latitude: " + mLatitude +
                ", longitude: " + mLongitude +
                ", altitude: " + mAltitude +
                ", speed: " + mSpeed +
                ", bearing: " + mBearing +
                ", accuracy: " + mAccuracy +
                '}';
    }

    /**
     * Slowly drifting error like a real receiver has: successive fixes stay close to each other, so
     * the speed an app computes from two fixes matches the speed we report. One state per process.
     */
    private static final class Drift {
        private static final Random RANDOM = new Random();
        private static final double ALTITUDE_BASE = 30 + RANDOM.nextDouble() * 20; // placeholder, no terrain data
        private static double east;  // meters
        private static double north; // meters
        private static double accuracy = 5 + RANDOM.nextDouble() * 4;

        static synchronized double[] nextOffset() {
            east = 0.95 * east + RANDOM.nextGaussian() * 0.4;
            north = 0.95 * north + RANDOM.nextGaussian() * 0.4;
            return new double[]{east, north};
        }

        static synchronized float nextAccuracy() {
            accuracy += (6 - accuracy) * 0.1 + RANDOM.nextGaussian() * 0.3;
            accuracy = Math.max(3, Math.min(15, accuracy));
            return (float) accuracy;
        }

        static synchronized double nextAltitude() {
            return ALTITUDE_BASE + RANDOM.nextGaussian() * 0.4;
        }

        static synchronized float restingSpeed() {
            return (float) Math.min(0.3, Math.abs(RANDOM.nextGaussian()) * 0.12);
        }

        static synchronized int satellites() {
            return 7 + RANDOM.nextInt(6);
        }
    }

    public Location convert2SystemLocation() {
        double[] offset = Drift.nextOffset();
        double lat = mLatitude + offset[1] / 111320.0;
        double lon = mLongitude + offset[0] / (111320.0 * Math.cos(Math.toRadians(mLatitude)));

        Location location = new Location(LocationManager.GPS_PROVIDER);
        location.setLatitude(lat);
        location.setLongitude(lon);

        float accuracy = mAccuracy > 0 ? mAccuracy : Drift.nextAccuracy();
        location.setAccuracy(accuracy);
        location.setAltitude(mAltitude != 0 ? mAltitude : Drift.nextAltitude());

        float speed = mSpeed > 0 ? mSpeed : Drift.restingSpeed();
        location.setSpeed(speed);
        // A receiver reports no bearing while it stands still
        if (mBearing != 0 && speed > 0.5f) {
            location.setBearing(mBearing);
        }

        location.setTime(System.currentTimeMillis());
        location.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            location.setVerticalAccuracyMeters(accuracy * 1.2f);
            location.setSpeedAccuracyMetersPerSecond(0.3f + Drift.restingSpeed());
            if (location.hasBearing()) {
                location.setBearingAccuracyDegrees(10f);
            }
        }

        Bundle extraBundle = new Bundle();
        int satelliteCount = Drift.satellites();
        extraBundle.putInt("satellites", satelliteCount);
        extraBundle.putInt("satellitesvalue", satelliteCount);
        location.setExtras(extraBundle);
        return location;
    }
}
