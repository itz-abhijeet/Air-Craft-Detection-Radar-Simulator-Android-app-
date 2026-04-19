package com.example.aircraftdetectionjava;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.FileProvider;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageReference;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends AppCompatActivity implements SensorEventListener {

    private static final String TAG = "PlaneTracker";
    private static final double EARTH_RADIUS = 6371000; // meters
    private static final double PLANE_ALTITUDE = 10000; // meters (h)

    private FusedLocationProviderClient fusedLocationClient;
    private SensorManager sensorManager;
    private Sensor accelerometer;
    private Sensor magnetometer;

    private float[] gravity = new float[3];
    private float[] geomagnetic = new float[3];
    private float azimuth = 0f;
    private float pitchAngle = 0f;

    private Location currentLocation;
    private Uri photoUri;
    private File photoFile;

    private TextView statusTextView;
    private Button captureButton;

    private ActivityResultLauncher<Uri> takePictureLauncher;
    private ActivityResultLauncher<String[]> permissionLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusTextView = findViewById(R.id.statusTextView);
        captureButton = findViewById(R.id.captureButton);

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);

        setupLaunchers();

        captureButton.setOnClickListener(v -> checkPermissionsAndCapture());

        refreshLocation();
    }

    private void setupLaunchers() {
        takePictureLauncher = registerForActivityResult(
                new ActivityResultContracts.TakePicture(),
                result -> {
                    if (result) {
                        uploadImageAndData();
                    } else {
                        Toast.makeText(this, "Photo capture failed", Toast.LENGTH_SHORT).show();
                    }
                }
        );

        permissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                result -> {
                    boolean cameraGranted = Boolean.TRUE.equals(result.get(Manifest.permission.CAMERA));
                    boolean locationGranted = Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_FINE_LOCATION));
                    if (cameraGranted && locationGranted) {
                        capturePhoto();
                    } else {
                        Toast.makeText(this, "Permissions required for camera and GPS", Toast.LENGTH_SHORT).show();
                    }
                }
        );
    }

    private void checkPermissionsAndCapture() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
                ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(new String[]{Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION});
        } else {
            capturePhoto();
        }
    }

    private void capturePhoto() {
        try {
            photoFile = createImageFile();
            photoUri = FileProvider.getUriForFile(this,
                    getApplicationContext().getPackageName() + ".fileprovider",
                    photoFile);
            takePictureLauncher.launch(photoUri);
        } catch (IOException ex) {
            Log.e(TAG, "Error creating image file", ex);
            Toast.makeText(this, "File creation error", Toast.LENGTH_SHORT).show();
        }
    }

    private File createImageFile() throws IOException {
        String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
        String imageFileName = "PLANE_" + timeStamp + "_";
        File storageDir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        return File.createTempFile(imageFileName, ".jpg", storageDir);
    }

    private void refreshLocation() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, new CancellationTokenSource().getToken())
                    .addOnSuccessListener(this, location -> {
                        if (location != null) {
                            currentLocation = location;
                            updateUI();
                        }
                    });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (accelerometer != null) sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI);
        if (magnetometer != null) sensorManager.registerListener(this, magnetometer, SensorManager.SENSOR_DELAY_UI);
        refreshLocation();
    }

    @Override
    protected void onPause() {
        super.onPause();
        sensorManager.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            gravity = event.values.clone();
        } else if (event.sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD) {
            geomagnetic = event.values.clone();
        }

        if (gravity != null && geomagnetic != null) {
            float[] R = new float[9];
            float[] I = new float[9];
            boolean success = SensorManager.getRotationMatrix(R, I, gravity, geomagnetic);
            if (success) {
                float[] orientation = new float[3];
                SensorManager.getOrientation(R, orientation);
                azimuth = (float) Math.toDegrees(orientation[0]);
                pitchAngle = (float) Math.toDegrees(-orientation[1]);
                updateUI();
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void updateUI() {
        String status = String.format(Locale.getDefault(),
                "Location: %.4f, %.4f\nHeading: %.1f°, Pitch: %.1f°",
                currentLocation != null ? currentLocation.getLatitude() : 0,
                currentLocation != null ? currentLocation.getLongitude() : 0,
                azimuth, pitchAngle);
        statusTextView.setText(status);
    }

    private void uploadImageAndData() {
        if (currentLocation == null) {
            Toast.makeText(this, "No GPS location available yet.", Toast.LENGTH_SHORT).show();
            refreshLocation();
            return;
        }

        Log.d(TAG, "Starting Firebase Upload...");
        StorageReference storageRef = FirebaseStorage.getInstance().getReference().child("planes/" + photoFile.getName());
        storageRef.putFile(photoUri)
                .addOnSuccessListener(taskSnapshot -> {
                    Log.d(TAG, "Storage Upload Success");
                    storageRef.getDownloadUrl().addOnSuccessListener(uri -> {
                        saveRecordToDatabase(uri.toString());
                    });
                })
                .addOnFailureListener(e -> {
                    Log.e(TAG, "Storage Upload Failed", e);
                    Toast.makeText(this, "Upload failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
    }

    private void saveRecordToDatabase(String imageUrl) {
        double userLat = currentLocation.getLatitude();
        double userLon = currentLocation.getLongitude();

        double safePitch = Math.max(0.1, Math.min(89.9, pitchAngle));
        double distance = PLANE_ALTITUDE * Math.tan(Math.toRadians(90 - safePitch));

        double[] planeCoords = estimatePlanePosition(userLat, userLon, distance, azimuth);

        DatabaseReference dbRef = FirebaseDatabase.getInstance().getReference("plane_trackings");
        String key = dbRef.push().getKey();

        Map<String, Object> data = new HashMap<>();
        data.put("imageUrl", imageUrl);
        data.put("userLat", userLat);
        data.put("userLon", userLon);
        data.put("estimatedPlaneLat", planeCoords[0]);
        data.put("estimatedPlaneLon", planeCoords[1]);
        data.put("heading", azimuth);
        data.put("timestamp", System.currentTimeMillis());

        if (key != null) {
            dbRef.child(key).setValue(data)
                    .addOnSuccessListener(aVoid -> {
                        Log.d(TAG, "Database Write Success");
                        Toast.makeText(this, "Plane tracked and saved!", Toast.LENGTH_LONG).show();
                    })
                    .addOnFailureListener(e -> {
                        Log.e(TAG, "Database Write Failed", e);
                        Toast.makeText(this, "DB Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    });
        }
    }

    private double[] estimatePlanePosition(double lat, double lon, double distance, double bearing) {
        double latRad = Math.toRadians(lat);
        double lonRad = Math.toRadians(lon);
        double bearingRad = Math.toRadians(bearing);
        double dR = distance / EARTH_RADIUS;

        double pLatRad = Math.asin(Math.sin(latRad) * Math.cos(dR) +
                Math.cos(latRad) * Math.sin(dR) * Math.cos(bearingRad));
        double pLonRad = lonRad + Math.atan2(Math.sin(bearingRad) * Math.sin(dR) * Math.cos(latRad),
                Math.cos(dR) - Math.sin(latRad) * Math.sin(pLatRad));

        return new double[]{Math.toDegrees(pLatRad), Math.toDegrees(pLonRad)};
    }
}
