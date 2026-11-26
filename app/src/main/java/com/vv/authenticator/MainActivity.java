package com.vv.authenticator;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.io.InputStream;
import java.util.List;

public class MainActivity extends AppCompatActivity implements EntryAdapter.Listener {

    private EntryStore store;
    private EntryAdapter adapter;
    private RecyclerView recyclerView;
    private TextView tvEmpty;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (adapter != null) {
                adapter.tick();
            }
            handler.postDelayed(this, 500L);
        }
    };

    private final ActivityResultLauncher<String> pickImage =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) {
                    handlePickedImage(uri);
                }
            });

    private final ActivityResultLauncher<Intent> scanLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Entry entry = ScannerActivity.fromResult(result.getData());
                    if (entry != null) {
                        addEntry(entry);
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        store = new EntryStore(this);
        recyclerView = findViewById(R.id.recyclerView);
        tvEmpty = findViewById(R.id.tvEmpty);

        adapter = new EntryAdapter(recyclerView, this);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);

        FloatingActionButton fab = findViewById(R.id.fabAdd);
        fab.setOnClickListener(v -> showAddDialog());

        reload();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
    }

    private void reload() {
        List<Entry> list = store.load();
        adapter.setItems(list);
        tvEmpty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        if (!list.isEmpty()) {
            recyclerView.scrollToPosition(0);
        }
    }

    private void showAddDialog() {
        final CharSequence[] options = {"扫描二维码", "从相册选择二维码图片", "手动输入密钥"};
        new AlertDialog.Builder(this)
                .setTitle("添加验证器")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        scanLauncher.launch(new Intent(this, ScannerActivity.class));
                    } else if (which == 1) {
                        pickImage.launch("image/*");
                    } else {
                        showManualDialog();
                    }
                })
                .show();
    }

    private void showManualDialog() {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_manual, null);
        final EditText etName = view.findViewById(R.id.etName);
        final EditText etIssuer = view.findViewById(R.id.etIssuer);
        final EditText etSecret = view.findViewById(R.id.etSecret);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("手动添加")
                .setView(view)
                .setNegativeButton("取消", null)
                .setPositiveButton("添加", null)
                .create();

        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = etName.getText().toString().trim();
                    String issuer = etIssuer.getText().toString().trim();
                    String secret = OtpAuthParser.normalizeSecret(etSecret.getText().toString());

                    if (name.isEmpty()) {
                        etName.setError("请填写名称");
                        return;
                    }
                    if (secret.isEmpty()) {
                        etSecret.setError("请填写密钥");
                        return;
                    }
                    try {
                        if (Totp.base32Decode(secret).length == 0) {
                            throw new IllegalArgumentException();
                        }
                    } catch (IllegalArgumentException e) {
                        etSecret.setError("密钥不是有效的 Base32 格式");
                        return;
                    }

                    Entry entry = new Entry();
                    entry.name = name;
                    entry.issuer = issuer;
                    entry.secret = secret;
                    if (addEntry(entry)) {
                        dialog.dismiss();
                    }
                }));

        dialog.show();
    }

    private void handlePickedImage(Uri uri) {
        final Bitmap bitmap = loadBitmap(uri, 1600);
        if (bitmap == null) {
            toast("无法读取这张图片");
            return;
        }
        new Thread(() -> {
            final String text = QrDecoder.decodeBitmap(bitmap);
            runOnUiThread(() -> {
                if (text == null || text.trim().isEmpty()) {
                    toast("图片里没有识别到二维码，换一张清晰的试试");
                    return;
                }
                try {
                    addEntry(OtpAuthParser.parse(text));
                } catch (OtpAuthParser.ParseException e) {
                    toast(e.getMessage());
                }
            });
        }).start();
    }

    /** 按最大边缩放读取图片，避免大图 OOM。 */
    private Bitmap loadBitmap(Uri uri, int maxSize) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            int sample = 1;
            while (bounds.outWidth / sample > maxSize || bounds.outHeight / sample > maxSize) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(in, null, opts);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private boolean addEntry(Entry entry) {
        List<Entry> list = store.load();
        for (Entry existing : list) {
            if (existing.secret != null && existing.secret.equalsIgnoreCase(entry.secret)) {
                toast("这个验证器已经添加过了");
                return false;
            }
        }
        list.add(entry);
        if (!store.save(list)) {
            toast("保存失败，请重试");
            return false;
        }
        reload();
        toast("已添加：" + entry.title());
        return true;
    }

    @Override
    public void onCopy(Entry entry) {
        String code = Totp.currentCode(entry.secret, entry.digits, entry.period, entry.algorithm);
        if ("------".equals(code)) {
            toast("验证码生成失败，请检查密钥");
            return;
        }
        ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) {
            return;
        }
        manager.setPrimaryClip(ClipData.newPlainText("验证码", code));
        toast("已复制验证码 " + code);
    }

    @Override
    public void onDeleteRequest(Entry entry) {
        new AlertDialog.Builder(this)
                .setTitle("删除验证器")
                .setMessage("确定删除「" + entry.title() + "」吗？删除后无法恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    if (store.delete(entry.id)) {
                        reload();
                        toast("已删除");
                    } else {
                        toast("删除失败，请重试");
                    }
                })
                .show();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
