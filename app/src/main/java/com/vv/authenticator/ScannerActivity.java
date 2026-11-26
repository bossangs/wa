package com.vv.authenticator;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Size;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 摄像头实时扫描 otpauth 二维码。
 */
public class ScannerActivity extends AppCompatActivity {

    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_ISSUER = "issuer";
    public static final String EXTRA_SECRET = "secret";
    public static final String EXTRA_DIGITS = "digits";
    public static final String EXTRA_PERIOD = "period";
    public static final String EXTRA_ALGORITHM = "algorithm";

    private static final int REQ_CAMERA = 1201;
    private static final long DECODE_INTERVAL_MS = 250L;

    private PreviewView previewView;
    private View layoutPermission;
    private ProcessCameraProvider cameraProvider;
    private ExecutorService analyzerExecutor;
    private volatile boolean finished = false;
    private long lastAttempt = 0L;
    private String lastRejected = "";
    private long lastRejectedAt = 0L;
    private boolean askedOnce = false;

    public static Entry fromResult(Intent data) {
        if (data == null) {
            return null;
        }
        String secret = data.getStringExtra(EXTRA_SECRET);
        if (secret == null || secret.isEmpty()) {
            return null;
        }
        Entry entry = new Entry();
        entry.name = data.getStringExtra(EXTRA_NAME);
        entry.issuer = data.getStringExtra(EXTRA_ISSUER);
        entry.secret = secret;
        entry.digits = data.getIntExtra(EXTRA_DIGITS, 6);
        entry.period = data.getIntExtra(EXTRA_PERIOD, 30);
        entry.algorithm = data.getStringExtra(EXTRA_ALGORITHM);
        if (entry.name == null) {
            entry.name = "";
        }
        if (entry.issuer == null) {
            entry.issuer = "";
        }
        if (entry.algorithm == null) {
            entry.algorithm = "SHA1";
        }
        return entry;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scanner);

        previewView = findViewById(R.id.previewView);
        layoutPermission = findViewById(R.id.layoutPermission);
        analyzerExecutor = Executors.newSingleThreadExecutor();

        findViewById(R.id.btnClose).setOnClickListener(v -> finish());
        findViewById(R.id.btnGrant).setOnClickListener(v -> requestCamera());

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            layoutPermission.setVisibility(View.GONE);
            startCamera();
        } else {
            layoutPermission.setVisibility(View.VISIBLE);
            requestCamera();
        }
    }

    private void requestCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
            return;
        }
        boolean permanentlyDenied = askedOnce
                && !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA);
        if (permanentlyDenied) {
            Toast.makeText(this, "请在系统设置里允许相机权限", Toast.LENGTH_LONG).show();
            try {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception ignored) {
            }
            return;
        }
        askedOnce = true;
        ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
    }

    private void startCamera() {
        layoutPermission.setVisibility(View.GONE);
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                cameraProvider = future.get();

                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());

                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setTargetResolution(new Size(1280, 720))
                        .build();
                analysis.setAnalyzer(analyzerExecutor, this::analyzeFrame);

                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);
            } catch (Exception e) {
                Toast.makeText(this, "相机启动失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                layoutPermission.setVisibility(View.VISIBLE);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void analyzeFrame(ImageProxy image) {
        long now = System.currentTimeMillis();
        if (finished || now - lastAttempt < DECODE_INTERVAL_MS) {
            image.close();
            return;
        }
        lastAttempt = now;

        String text;
        try {
            text = QrDecoder.decode(image);
        } catch (Throwable t) {
            text = null;
        } finally {
            image.close();
        }

        if (text == null || text.trim().isEmpty()) {
            return;
        }
        onQrFound(text.trim());
    }

    private void onQrFound(String text) {
        if (finished) {
            return;
        }
        Entry entry;
        try {
            entry = OtpAuthParser.parse(text);
        } catch (OtpAuthParser.ParseException e) {
            long now = System.currentTimeMillis();
            if (!text.equals(lastRejected) || now - lastRejectedAt > 4000) {
                lastRejected = text;
                lastRejectedAt = now;
                final String message = e.getMessage();
                runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
            }
            return;
        }

        finished = true;
        runOnUiThread(() -> {
            Intent data = new Intent();
            data.putExtra(EXTRA_NAME, entry.name);
            data.putExtra(EXTRA_ISSUER, entry.issuer);
            data.putExtra(EXTRA_SECRET, entry.secret);
            data.putExtra(EXTRA_DIGITS, entry.digits);
            data.putExtra(EXTRA_PERIOD, entry.period);
            data.putExtra(EXTRA_ALGORITHM, entry.algorithm);
            setResult(RESULT_OK, data);
            finish();
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAMERA) {
            return;
        }
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            layoutPermission.setVisibility(View.VISIBLE);
            Toast.makeText(this, "没有相机权限，无法扫码", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        finished = true;
        if (cameraProvider != null) {
            try {
                cameraProvider.unbindAll();
            } catch (Throwable ignored) {
            }
        }
        if (analyzerExecutor != null) {
            analyzerExecutor.shutdown();
        }
        super.onDestroy();
    }
}
