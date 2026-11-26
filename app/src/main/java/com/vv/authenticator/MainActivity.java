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
import android.widget.Button;
import android.widget.CheckBox;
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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity implements EntryAdapter.Listener {

    private EntryStore store;
    private EntryAdapter adapter;
    private RecyclerView recyclerView;
    private TextView tvEmpty;

    private String pendingExportJson;
    private String pendingExportName;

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

    /** 「导出到文件」：系统文件选择器新建一个 .json。 */
    private final ActivityResultLauncher<String> createDocLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), uri -> {
                if (uri != null) {
                    writeExportFile(uri);
                }
            });

    /** 「从文件导入」：系统文件选择器挑一个备份文件。 */
    private final ActivityResultLauncher<String[]> openDocLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    importFromUri(uri);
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

        findViewById(R.id.btnSync).setOnClickListener(v -> showSyncDialog());
        findViewById(R.id.btnBackup).setOnClickListener(v -> showBackupDialog());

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
                if (!isAlive()) {
                    return;
                }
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
        autoBackup();
        return true;
    }

    // ---------------- 云同步 ----------------

    private void showSyncDialog() {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_sync, null);
        final EditText etUrl = view.findViewById(R.id.etSyncUrl);
        final EditText etToken = view.findViewById(R.id.etSyncToken);
        final CheckBox cbAuto = view.findViewById(R.id.cbAutoSync);
        final Button btnRestore = view.findViewById(R.id.btnCloudRestore);
        final Button btnBackup = view.findViewById(R.id.btnCloudBackup);

        etUrl.setText(CfSync.getBaseUrl(this));
        etToken.setText(CfSync.getToken(this));
        cbAuto.setChecked(CfSync.isAutoSync(this));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("云同步")
                .setView(view)
                .setNegativeButton("关闭", null)
                .setPositiveButton("保存设置", null)
                .create();

        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    if (!saveSyncSettings(etUrl, etToken, cbAuto)) {
                        return;
                    }
                    toast(cbAuto.isChecked() ? "云同步设置已保存，增删后会自动备份" : "云同步设置已保存");
                    dialog.dismiss();
                }));

        btnRestore.setOnClickListener(v -> {
            if (!saveSyncSettings(etUrl, etToken, cbAuto)) {
                return;
            }
            doCloudRestore(dialog);
        });

        btnBackup.setOnClickListener(v -> {
            if (!saveSyncSettings(etUrl, etToken, cbAuto)) {
                return;
            }
            doCloudBackup(dialog);
        });

        dialog.show();
    }

    private boolean saveSyncSettings(EditText etUrl, EditText etToken, CheckBox cbAuto) {
        String token = etToken.getText().toString().trim();
        if (token.isEmpty()) {
            etToken.setError("请填写同步口令");
            return false;
        }
        String url = CfSync.normalizeBaseUrl(etUrl.getText().toString());
        CfSync.setBaseUrl(this, url);
        CfSync.setToken(this, token);
        CfSync.setAutoSync(this, cbAuto.isChecked());
        etUrl.setText(url);
        return true;
    }

    private void doCloudRestore(AlertDialog settingsDialog) {
        final AlertDialog progress = showProgress("正在从云端恢复…");
        new Thread(() -> {
            String error = null;
            List<Entry> incoming = null;
            try {
                String plain = CfSync.fetchBackup(MainActivity.this);
                incoming = BackupCodec.parse(plain);
            } catch (CfSync.SyncException e) {
                error = e.getMessage();
            } catch (BackupCodec.ParseException e) {
                error = "云端备份内容无法识别：" + e.getMessage();
            }
            final String err = error;
            final List<Entry> restored = incoming;
            runOnUiThread(() -> {
                if (!isAlive()) {
                    return;
                }
                progress.dismiss();
                if (err != null) {
                    showSyncResult("恢复失败", err);
                    return;
                }
                int[] result = mergeEntries(restored);
                if (result[0] < 0) {
                    showSyncResult("恢复失败", "本地保存失败，请重试");
                    return;
                }
                if (settingsDialog != null && settingsDialog.isShowing()) {
                    settingsDialog.dismiss();
                }
                StringBuilder msg = new StringBuilder();
                msg.append("云端共 ").append(restored.size()).append(" 条，新增 ").append(result[0]).append(" 条");
                if (result[1] > 0) {
                    msg.append("，跳过 ").append(result[1]).append(" 条本地已存在");
                }
                showSyncResult("恢复完成", msg.toString());
            });
        }).start();
    }

    private void doCloudBackup(AlertDialog settingsDialog) {
        final List<Entry> snapshot = store.load();
        if (snapshot.isEmpty()) {
            toast("本地还没有验证器，没什么可备份的");
            return;
        }
        final AlertDialog progress = showProgress("正在备份到云端…");
        new Thread(() -> {
            String error = null;
            try {
                CfSync.uploadBackup(MainActivity.this, BackupCodec.toSyncJson(snapshot));
            } catch (CfSync.SyncException e) {
                error = e.getMessage();
            }
            final String err = error;
            runOnUiThread(() -> {
                if (!isAlive()) {
                    return;
                }
                progress.dismiss();
                if (err != null) {
                    showSyncResult("备份失败", err);
                    return;
                }
                if (settingsDialog != null && settingsDialog.isShowing()) {
                    settingsDialog.dismiss();
                }
                showSyncResult("备份完成", "已把 " + snapshot.size() + " 条验证器加密上传到云端");
            });
        }).start();
    }

    /** 增删验证器后，如果开了自动备份就静默上传。 */
    private void autoBackup() {
        if (!CfSync.isAutoSync(this) || !CfSync.isConfigured(this)) {
            return;
        }
        final List<Entry> snapshot = store.load();
        new Thread(() -> {
            String error = null;
            try {
                CfSync.uploadBackup(MainActivity.this, BackupCodec.toSyncJson(snapshot));
            } catch (CfSync.SyncException e) {
                error = e.getMessage();
            }
            final String err = error;
            runOnUiThread(() -> {
                if (!isAlive()) {
                    return;
                }
                if (err == null) {
                    toast("已自动备份到云端（" + snapshot.size() + " 条）");
                } else {
                    toast("自动备份失败：" + err);
                }
            });
        }).start();
    }

    // ---------------- 本地导出 / 导入 ----------------

    private void showBackupDialog() {
        final List<Entry> list = store.load();
        final CharSequence[] options = {
                "查看明文密钥（可复制）",
                "导出到文件（JSON）",
                "分享备份",
                "复制全部 otpauth 链接",
                "从文件导入"
        };
        new AlertDialog.Builder(this)
                .setTitle("本地备份（本地共 " + list.size() + " 条）")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        showKeysDialog();
                    } else if (which == 1) {
                        exportToFile();
                    } else if (which == 2) {
                        shareBackup();
                    } else if (which == 3) {
                        copyOtpAuthLinks();
                    } else {
                        openDocLauncher.launch(new String[]{"*/*"});
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 明文密钥：逐条 otpauth 链接 + 格式化 JSON，可一键复制。 */
    private void showKeysDialog() {
        final List<Entry> list = store.load();
        if (list.isEmpty()) {
            toast("本地还没有验证器");
            return;
        }
        final String links = BackupCodec.toOtpAuthLinks(list);
        final String json = BackupCodec.toBackupJson(list);

        View view = LayoutInflater.from(this).inflate(R.layout.dialog_keys, null);
        TextView tvKeys = view.findViewById(R.id.tvKeys);
        tvKeys.setText("otpauth 链接（每行一条）\n" + links + "\n\nJSON 格式\n" + json);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("明文密钥（共 " + list.size() + " 条）")
                .setView(view)
                .setNegativeButton("关闭", null)
                .create();

        view.findViewById(R.id.btnCopyLinks).setOnClickListener(v ->
                copyToClipboard("otpauth", links, "已复制 " + list.size() + " 条 otpauth 链接"));
        view.findViewById(R.id.btnCopyJson).setOnClickListener(v ->
                copyToClipboard("JSON", json, "已复制 JSON 备份（" + list.size() + " 条）"));

        dialog.show();
    }

    private void copyToClipboard(String label, String text, String toastMessage) {
        ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) {
            toast("复制失败：剪贴板不可用");
            return;
        }
        manager.setPrimaryClip(ClipData.newPlainText(label, text));
        toast(toastMessage);
    }

    private void exportToFile() {
        List<Entry> list = store.load();
        if (list.isEmpty()) {
            toast("本地还没有验证器，没什么可导出的");
            return;
        }
        pendingExportJson = BackupCodec.toBackupJson(list);
        pendingExportName = "authenticator-backup-"
                + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".json";
        try {
            createDocLauncher.launch(pendingExportName);
        } catch (Exception e) {
            toast("这台手机没有可用的文件保存应用");
        }
    }

    private void writeExportFile(Uri uri) {
        final String data = pendingExportJson;
        final String name = pendingExportName;
        if (data == null) {
            return;
        }
        new Thread(() -> {
            boolean ok = false;
            try (OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                if (os != null) {
                    os.write(data.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    ok = true;
                }
            } catch (IOException ignored) {
                ok = false;
            }
            final boolean done = ok;
            runOnUiThread(() -> {
                if (!isAlive()) {
                    return;
                }
                pendingExportJson = null;
                pendingExportName = null;
                toast(done ? "已导出：" + (name == null ? "备份文件" : name) : "导出失败，换个保存位置再试");
            });
        }).start();
    }

    private void shareBackup() {
        List<Entry> list = store.load();
        if (list.isEmpty()) {
            toast("本地还没有验证器，没什么可分享的");
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "验证器备份");
        send.putExtra(Intent.EXTRA_TEXT, BackupCodec.toBackupJson(list));
        try {
            startActivity(Intent.createChooser(send, "分享备份"));
        } catch (Exception e) {
            toast("没有可分享的应用");
        }
    }

    private void copyOtpAuthLinks() {
        List<Entry> list = store.load();
        if (list.isEmpty()) {
            toast("本地还没有验证器");
            return;
        }
        String links = BackupCodec.toOtpAuthLinks(list);
        copyToClipboard("otpauth", links, "已复制 " + list.size() + " 条 otpauth 链接");
    }

    private void importFromUri(Uri uri) {
        final AlertDialog progress = showProgress("正在读取备份文件…");
        new Thread(() -> {
            String error = null;
            List<Entry> incoming = null;
            try {
                String text = readTextFile(uri);
                incoming = BackupCodec.parse(text);
            } catch (IOException e) {
                error = "读取文件失败：" + (e.getMessage() == null ? "无法打开" : e.getMessage());
            } catch (BackupCodec.ParseException e) {
                error = e.getMessage();
            }
            final String err = error;
            final List<Entry> imported = incoming;
            runOnUiThread(() -> {
                if (!isAlive()) {
                    return;
                }
                progress.dismiss();
                if (err != null) {
                    showSyncResult("导入失败", err);
                    return;
                }
                int[] result = mergeEntries(imported);
                if (result[0] < 0) {
                    showSyncResult("导入失败", "本地保存失败，请重试");
                    return;
                }
                StringBuilder msg = new StringBuilder();
                msg.append("文件里共 ").append(imported.size()).append(" 条，新增 ").append(result[0]).append(" 条");
                if (result[1] > 0) {
                    msg.append("，跳过 ").append(result[1]).append(" 条本地已存在");
                }
                showSyncResult("导入完成", msg.toString());
            });
        }).start();
    }

    private String readTextFile(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("无法打开文件");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 4 * 1024 * 1024) {
                    throw new IOException("文件太大");
                }
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** 按密钥去重合并，返回 {新增条数, 跳过条数}；保存失败时第一项为 -1。 */
    private int[] mergeEntries(List<Entry> incoming) {
        List<Entry> list = store.load();
        int added = 0;
        int skipped = 0;
        for (Entry e : incoming) {
            boolean exists = false;
            for (Entry existing : list) {
                if (existing.secret != null && existing.secret.equalsIgnoreCase(e.secret)) {
                    exists = true;
                    break;
                }
            }
            if (exists) {
                skipped++;
            } else {
                list.add(e);
                added++;
            }
        }
        if (added > 0 && !store.save(list)) {
            return new int[]{-1, skipped};
        }
        reload();
        return new int[]{added, skipped};
    }

    // ---------------- 通用 ----------------

    private AlertDialog showProgress(String message) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setMessage(message)
                .setCancelable(false)
                .create();
        dialog.show();
        return dialog;
    }

    private void showSyncResult(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("好", null)
                .show();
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
                        autoBackup();
                    } else {
                        toast("删除失败，请重试");
                    }
                })
                .show();
    }

    private boolean isAlive() {
        return !isFinishing() && !isDestroyed();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
