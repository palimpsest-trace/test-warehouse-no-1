package com.example.vaultm0;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class NoteEditorActivity extends Activity {

    private static final int VERSION_LIMIT = 5;
    private static final long AUTOSAVE_DELAY_MS = 1200L;

    private String entryId;
    private String relPath;
    private String displayName;
    private String mode;
    private String safUri;

    private EditText editor;
    private TextView saveStatus;
    private Button backButton;
    private Button openOtherButton;
    private Button manualSaveButton;

    private VaultDb db;
    private boolean dirty = false;
    private boolean loading = false;
    private final Runnable autoSaveRunnable = this::doSave;
    private String lastSavedContent = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent i = getIntent();
        entryId = i.getStringExtra("entry_id");
        relPath = i.getStringExtra("rel_path");
        displayName = i.getStringExtra("display_name");
        mode = i.getStringExtra("mode");
        safUri = i.getStringExtra("saf_uri");

        if (entryId == null) entryId = "";
        if (relPath == null) relPath = "";
        if (displayName == null) displayName = "";
        if (mode == null) mode = "NONE";
        if (safUri == null) safUri = "";

        db = new VaultDb(this);

        buildUi();
        loadInitialContent(i.getStringExtra("initial_content"));
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(20, 20, 20, 20);

        TextView title = new TextView(this);
        title.setTextSize(16);
        title.setText("笔记：" + displayName);

        editor = new EditText(this);
        editor.setTextSize(15);
        editor.setGravity(android.view.Gravity.TOP
                | android.view.Gravity.START);
        editor.setMinLines(8);

        saveStatus = new TextView(this);
        saveStatus.setTextSize(12);

        LinearLayout btnBar = new LinearLayout(this);
        btnBar.setOrientation(LinearLayout.HORIZONTAL);

        backButton = new Button(this);
        backButton.setText("返回");
        backButton.setOnClickListener(v -> finishWithSave());

        manualSaveButton = new Button(this);
        manualSaveButton.setText("立即保存");
        manualSaveButton.setOnClickListener(v -> doSave());

        openOtherButton = new Button(this);
        openOtherButton.setText("用其它应用打开");
        openOtherButton.setOnClickListener(v -> openWithOtherApp());

        btnBar.addView(backButton);
        btnBar.addView(manualSaveButton);
        btnBar.addView(openOtherButton);

        root.addView(title);
        root.addView(saveStatus);

        LinearLayout.LayoutParams editorLp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1
                );
        root.addView(editor, editorLp);
        root.addView(btnBar);

        setContentView(root);
    }

    private void loadInitialContent(String initial) {
        loading = true;
        if (initial != null) {
            editor.setText(initial);
            lastSavedContent = initial;
        }
        loading = false;

        editor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(
                    CharSequence s,
                    int start,
                    int count,
                    int after
            ) {
            }

            @Override
            public void onTextChanged(
                    CharSequence s,
                    int start,
                    int before,
                    int count
            ) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (loading) return;
                String cur = s.toString();
                if (!cur.equals(lastSavedContent)) {
                    dirty = true;
                    saveStatus.setText("有未保存改动，准备自动保存…");
                    scheduleAutoSave();
                }
            }
        });

        saveStatus.setText("自动保存已开启（延迟约 1 秒）");
    }

    private void scheduleAutoSave() {
        editor.removeCallbacks(autoSaveRunnable);
        editor.postDelayed(autoSaveRunnable, AUTOSAVE_DELAY_MS);
    }

    private void finishWithSave() {
        if (dirty) {
            doSave();
        }
        finish();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (dirty) {
            doSave();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        editor.removeCallbacks(autoSaveRunnable);
    }

    private void doSave() {
        String content = editor.getText().toString();
        if (content.equals(lastSavedContent)) {
            saveStatus.setText("已保存，无改动");
            dirty = false;
            return;
        }

        if ("NONE".equals(mode)) {
            saveStatus.setText("失败：无权限，不能保存。");
            return;
        }

        try {
            backupPreviousVersion();
            writeContent(content);
            lastSavedContent = content;
            dirty = false;
            updateDbPointer(content);
            String ts = new SimpleDateFormat(
                    "HH:mm:ss",
                    Locale.getDefault()
            ).format(new Date());
            saveStatus.setText("已保存：" + ts);
        } catch (Exception e) {
            saveStatus.setText(
                    "保存失败：" + e.getMessage()
            );
        }
    }

    private void updateDbPointer(String content) {
        try {
            File info = resolvePublicFile();
            long size = content.getBytes(StandardCharsets.UTF_8).length;
            long mtime = System.currentTimeMillis();
            if (info != null && info.exists()) {
                size = info.length();
                mtime = info.lastModified();
            }
            db.upsertMeta(
                    entryId,
                    "note",
                    displayName,
                    relPath,
                    size,
                    mtime,
                    null,
                    "ok",
                    "document",
                    1,
                    content
            );
        } catch (Exception ignored) {
        }
    }

    private File resolvePublicFile() {
        if (!"PUBLIC".equals(mode)) return null;
        File documents = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOCUMENTS
        );
        File vault = new File(documents, "Vault");
        return new File(vault, relPath);
    }

    private void writeContent(String content) throws Exception {
        if ("PUBLIC".equals(mode)) {
            File f = resolvePublicFile();
            if (f == null) {
                throw new Exception("公共文件路径为空");
            }
            File parent = f.getParentFile();
            if (parent != null
                    && !parent.exists()
                    && !parent.mkdirs()) {
                throw new Exception(
                        "不能创建目录：" + parent.getAbsolutePath()
                );
            }
            FileOutputStream out = new FileOutputStream(f);
            try {
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } finally {
                out.close();
            }
            return;
        }

        DocumentFile doc = resolveSafDoc();
        if (doc == null) {
            throw new Exception("找不到 SAF 笔记文件：" + relPath);
        }
        OutputStream out = getContentResolver()
                .openOutputStream(doc.getUri());
        if (out == null) {
            throw new Exception("打不开 SAF 输出流");
        }
        try {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } finally {
            out.close();
        }
    }

    private DocumentFile resolveSafDoc() {
        try {
            DocumentFile tree = DocumentFile.fromTreeUri(
                    this,
                    Uri.parse(safUri)
            );
            if (tree == null) return null;
            String[] parts = relPath.split("/");
            DocumentFile cur = tree;
            for (String part : parts) {
                if (TextUtils.isEmpty(part)) continue;
                cur = cur.findFile(part);
                if (cur == null) return null;
            }
            return cur;
        } catch (Exception e) {
            return null;
        }
    }

    private void backupPreviousVersion() {
        if (TextUtils.isEmpty(lastSavedContent)) {
            return;
        }
        try {
            if ("PUBLIC".equals(mode)) {
                File notes = new File(
                        Environment.getExternalStoragePublicDirectory(
                                Environment.DIRECTORY_DOCUMENTS
                        ),
                        "Vault/notes"
                );
                File hist = new File(notes, ".history");
                if (!hist.exists() && !hist.mkdirs()) return;
                String ts = new SimpleDateFormat(
                        "yyyyMMdd-HHmmss-SSS",
                        Locale.getDefault()
                ).format(new Date());
                File bak = new File(
                        hist,
                        relPath.replace('/', '_') + "." + ts + ".bak"
                );
                FileOutputStream out = new FileOutputStream(bak);
                try {
                    out.write(lastSavedContent.getBytes(
                            StandardCharsets.UTF_8
                    ));
                    out.flush();
                } finally {
                    out.close();
                }
                trimVersionsPublic(hist);
            }
        } catch (Exception ignored) {
        }
    }

    private void trimVersionsPublic(File hist) {
        try {
            String prefix = relPath.replace('/', '_') + ".";
            File[] files = hist.listFiles();
            if (files == null) return;
            List<File> matched = new ArrayList<>();
            for (File f : files) {
                if (f.getName().startsWith(prefix)) {
                    matched.add(f);
                }
            }
            if (matched.size() <= VERSION_LIMIT) return;
            matched.sort((a, b) ->
                    Long.compare(a.lastModified(), b.lastModified())
            );
            int toRemove = matched.size() - VERSION_LIMIT;
            for (int i = 0; i < toRemove; i++) {
                matched.get(i).delete();
            }
        } catch (Exception ignored) {
        }
    }

    private void openWithOtherApp() {
        try {
            if ("PUBLIC".equals(mode)) {
                File f = resolvePublicFile();
                if (f == null || !f.exists()) {
                    saveStatus.setText(
                            "失败：文件不存在，先保存一次。"
                    );
                    return;
                }
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(
                        Uri.fromFile(f),
                        "text/markdown"
                );
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
            } else {
                DocumentFile doc = resolveSafDoc();
                if (doc == null) {
                    saveStatus.setText("失败：找不到 SAF 文件。");
                    return;
                }
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(
                        doc.getUri(),
                        "text/markdown"
                );
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
            }
        } catch (Exception e) {
            saveStatus.setText(
                    "失败：用其它应用打开：" + e.getMessage()
            );
        }
    }
}
// CHECKSUM: 331-11290
