package com.example.vaultm0;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_SAF = 2001;
    private static final int REQ_BASIC_STORAGE = 2002;
    private static final int REQ_PICK_FILE = 2003;

    private static final String PREF_SAF = "saf_uri";
    private static final String TEST_TEXT = "M0 公共目录测试文件\n";

    private TextView rootView;
    private TextView statusView;
    private TextView listView;

    private SharedPreferences prefs;
    private VaultDb db;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences("vault_m0", MODE_PRIVATE);
        db = new VaultDb(this);

        buildUi();
        refreshUi();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);

        rootView = new TextView(this);
        rootView.setTextSize(16);

        Button allFiles = new Button(this);
        allFiles.setText("允许访问所有文件");
        allFiles.setOnClickListener(v -> requestAllFilesAccess());

        Button chooseSaf = new Button(this);
        chooseSaf.setText("改用选择文件夹");
        chooseSaf.setOnClickListener(v -> chooseSafFolder());

        Button putTest = new Button(this);
        putTest.setText("放入测试文件");
        putTest.setOnClickListener(v -> putTestFile());

        Button pickFile = new Button(this);
        pickFile.setText("选择一个文件并复制进来");
        pickFile.setOnClickListener(v -> pickFile());

        Button rebuild = new Button(this);
        rebuild.setText("按公共目录重建索引");
        rebuild.setOnClickListener(v -> rebuildIndex());

        statusView = new TextView(this);
        statusView.setTextSize(14);
        statusView.setPadding(0, 12, 0, 12);

        listView = new TextView(this);
        listView.setTextSize(14);
        listView.setPadding(0, 12, 0, 12);

        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(listView);

        root.addView(rootView);
        root.addView(allFiles);
        root.addView(chooseSaf);
        root.addView(putTest);
        root.addView(pickFile);
        root.addView(rebuild);
        root.addView(statusView);
        root.addView(
                scrollView,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1
                )
        );

        setContentView(root);
    }

    private File publicVault() {
        File documents = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOCUMENTS
        );
        return new File(documents, "Vault");
    }

    private boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return false;
    }

    private String currentMode() {
        if (hasAllFilesAccess()) {
            return "PUBLIC";
        }
        String saf = prefs.getString(PREF_SAF, "");
        if (!TextUtils.isEmpty(saf)) {
            return "SAF";
        }
        return "NONE";
    }

    private void refreshUi() {
        String mode = currentMode();

        if ("PUBLIC".equals(mode)) {
            rootView.setText("当前根：所有文件访问\n" + publicVault().getAbsolutePath());
        } else if ("SAF".equals(mode)) {
            rootView.setText("当前根：SAF 降级\n" + prefs.getString(PREF_SAF, ""));
        } else {
            rootView.setText("当前根：未授权\n请允许所有文件访问，或改用选择文件夹。");
        }

        listView.setText(db.listText());
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            Intent i = new Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())
            );
            try {
                startActivity(i);
            } catch (Exception e) {
                Intent fallback = new Intent(
                        Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION
                );
                startActivity(fallback);
            }
            statusView.setText("请在系统设置中允许本应用访问所有文件，然后返回本应用。");
        } else {
            requestPermissions(
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_BASIC_STORAGE
            );
        }
    }

    private void chooseSafFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        );
        startActivityForResult(i, REQ_SAF);
    }

    private void pickFile() {
        if ("NONE".equals(currentMode())) {
            statusView.setText("失败：当前没有可用根。先允许所有文件访问，或改用选择文件夹。");
            return;
        }

        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(i, REQ_PICK_FILE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_SAF && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri == null) {
                statusView.setText("失败：没有拿到 SAF 目录 URI。");
                return;
            }

            try {
                getContentResolver().takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                );
                prefs.edit().putString(PREF_SAF, uri.toString()).apply();
                statusView.setText("已保存 SAF 授权目录。");
            } catch (Exception e) {
                statusView.setText("失败：保存 SAF 授权失败：" + e.getMessage());
            }

            refreshUi();
            return;
        }

        if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri == null) {
                statusView.setText("失败：没有拿到文件 URI。");
                return;
            }
            copySelectedFile(uri);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshUi();
    }

    private void putTestFile() {
        String mode = currentMode();

        if ("PUBLIC".equals(mode)) {
            putTestPublic();
        } else if ("SAF".equals(mode)) {
            putTestSaf();
        } else {
            statusView.setText("失败：无权限。先允许所有文件访问，或改用选择文件夹。");
        }
    }

    private void putTestPublic() {
        File vault = publicVault();
        File inbox = new File(vault, "inbox");

        if (!inbox.exists() && !inbox.mkdirs()) {
            statusView.setText(
                    "失败：不能创建目录 " + inbox.getAbsolutePath()
                            + "（权限被拒或空间不足）"
            );
            return;
        }

        File test = new File(inbox, "m0-test.txt");
        if (test.exists()) {
            statusView.setText("已存在，不覆盖：" + test.getAbsolutePath());
            rebuildIndex();
            return;
        }

        try {
            FileOutputStream out = new FileOutputStream(test);
            out.write(TEST_TEXT.getBytes(StandardCharsets.UTF_8));
            out.close();
            statusView.setText("已写入：" + test.getAbsolutePath());
            rebuildIndex();
        } catch (Exception e) {
            statusView.setText(
                    "失败：写入 " + test.getAbsolutePath() + "：" + e.getMessage()
            );
        }
    }

    private void putTestSaf() {
        String saf = prefs.getString(PREF_SAF, "");
        if (TextUtils.isEmpty(saf)) {
            statusView.setText("失败：没有 SAF 授权目录。");
            return;
        }

        DocumentFile tree = DocumentFile.fromTreeUri(this, Uri.parse(saf));
        if (tree == null || !tree.exists()) {
            statusView.setText("失败：SAF 目录不存在或授权失效。");
            return;
        }

        DocumentFile inbox = tree.findFile("inbox");
        if (inbox == null || !inbox.isDirectory()) {
            inbox = tree.createDirectory("inbox");
        }
        if (inbox == null) {
            statusView.setText("失败：不能创建 inbox（权限被拒）。");
            return;
        }

        DocumentFile test = inbox.findFile("m0-test.txt");
        if (test != null) {
            statusView.setText("已存在，不覆盖：" + test.getUri());
            rebuildIndex();
            return;
        }

        test = inbox.createFile("text/plain", "m0-test.txt");
        if (test == null) {
            statusView.setText("失败：不能创建 m0-test.txt（权限被拒）。");
            return;
        }

        try {
            OutputStream out = getContentResolver().openOutputStream(test.getUri());
            if (out == null) {
                statusView.setText("失败：打不开输出流：" + test.getUri());
                return;
            }
            out.write(TEST_TEXT.getBytes(StandardCharsets.UTF_8));
            out.close();
            statusView.setText("已写入：" + test.getUri());
            rebuildIndex();
        } catch (Exception e) {
            statusView.setText(
                    "失败：写入 " + test.getUri() + "：" + e.getMessage()
            );
        }
    }

    private void copySelectedFile(Uri sourceUri) {
        String mode = currentMode();

        if ("NONE".equals(mode)) {
            statusView.setText("失败：当前没有可用根，不能复制。");
            return;
        }

        String displayName = queryDisplayName(sourceUri);
        if (TextUtils.isEmpty(displayName)) {
            displayName = "selected-file";
        }

        if ("PUBLIC".equals(mode)) {
            copyToPublic(sourceUri, displayName);
        } else {
            copyToSaf(sourceUri, displayName);
        }
    }

    private String queryDisplayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(
                    uri,
                    new String[]{OpenableColumns.DISPLAY_NAME},
                    null,
                    null,
                    null
            );
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (!TextUtils.isEmpty(n)) {
                        return n;
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }

        String last = uri.getLastPathSegment();
        if (!TextUtils.isEmpty(last)) {
            int slash = last.lastIndexOf('/');
            if (slash >= 0) {
                last = last.substring(slash + 1);
            }
            int colon = last.lastIndexOf(':');
            if (colon >= 0) {
                last = last.substring(colon + 1);
            }
            if (!TextUtils.isEmpty(last)) {
                return last;
            }
        }

        return "selected-file";
    }

    private String uniquePublicName(File dir, String original) {
        if (!new File(dir, original).exists()) {
            return original;
        }

        int dot = original.lastIndexOf('.');
        String base = dot > 0 ? original.substring(0, dot) : original;
        String ext = dot > 0 ? original.substring(dot) : "";

        for (int n = 2; ; n++) {
            String candidate = base + " (" + n + ")" + ext;
            if (!new File(dir, candidate).exists()) {
                return candidate;
            }
        }
    }

    private String uniqueSafName(DocumentFile inbox, String original) {
        if (inbox.findFile(original) == null) {
            return original;
        }

        int dot = original.lastIndexOf('.');
        String base = dot > 0 ? original.substring(0, dot) : original;
        String ext = dot > 0 ? original.substring(dot) : "";

        for (int n = 2; ; n++) {
            String candidate = base + " (" + n + ")" + ext;
            if (inbox.findFile(candidate) == null) {
                return candidate;
            }
        }
    }

    private void copyToPublic(Uri sourceUri, String originalName) {
        File vault = publicVault();
        File inbox = new File(vault, "inbox");

        if (!inbox.exists() && !inbox.mkdirs()) {
            statusView.setText(
                    "失败：不能创建目录 " + inbox.getAbsolutePath()
                            + "（权限被拒或空间不足）"
            );
            return;
        }

        String finalName = uniquePublicName(inbox, originalName);
        File dest = new File(inbox, finalName);

        InputStream in = null;
        FileOutputStream out = null;
        boolean ok = false;

        try {
            in = getContentResolver().openInputStream(sourceUri);
            if (in == null) {
                statusView.setText("失败：打不开来源文件（没有可读来源）。");
                return;
            }

            out = new FileOutputStream(dest);
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
            out.flush();
            ok = true;
        } catch (Exception e) {
            statusView.setText(
                    "失败：复制到 " + dest.getAbsolutePath() + "：" + e.getMessage()
            );
        } finally {
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Exception ignored) {
            }
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Exception ignored) {
            }

            if (!ok && dest.exists()) {
                dest.delete();
            }
        }

        if (!ok) {
            return;
        }

        String rel = "inbox/" + dest.getName();
        db.upsert(
                "file:" + rel,
                "file",
                dest.getName(),
                rel,
                dest.length(),
                dest.lastModified(),
                null,
                "ok"
        );

        statusView.setText("已复制：" + dest.getAbsolutePath());
        refreshUi();
    }

    private void copyToSaf(Uri sourceUri, String originalName) {
        String saf = prefs.getString(PREF_SAF, "");
        if (TextUtils.isEmpty(saf)) {
            statusView.setText("失败：没有 SAF 授权目录。");
            return;
        }

        DocumentFile tree = DocumentFile.fromTreeUri(this, Uri.parse(saf));
        if (tree == null || !tree.exists()) {
            statusView.setText("失败：SAF 目录不存在或授权失效。");
            return;
        }

        DocumentFile inbox = tree.findFile("inbox");
        if (inbox == null || !inbox.isDirectory()) {
            inbox = tree.createDirectory("inbox");
        }
        if (inbox == null) {
            statusView.setText("失败：不能创建 inbox（权限被拒）。");
            return;
        }

        String finalName = uniqueSafName(inbox, originalName);
        String mime = getContentResolver().getType(sourceUri);
        if (TextUtils.isEmpty(mime)) {
            mime = "application/octet-stream";
        }

        DocumentFile dest = inbox.createFile(mime, finalName);
        if (dest == null) {
            statusView.setText(
                    "失败：不能创建目标文件 " + finalName + "（权限被拒或空间不足）。"
            );
            return;
        }

        InputStream in = null;
        OutputStream out = null;
        boolean ok = false;

        try {
            in = getContentResolver().openInputStream(sourceUri);
            if (in == null) {
                statusView.setText("失败：打不开来源文件（没有可读来源）。");
                return;
            }

            out = getContentResolver().openOutputStream(dest.getUri());
            if (out == null) {
                statusView.setText("失败：打不开目标输出流：" + dest.getUri());
                return;
            }

            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
            out.flush();
            ok = true;
        } catch (Exception e) {
            statusView.setText(
                    "失败：复制到 " + dest.getUri() + "：" + e.getMessage()
            );
        } finally {
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Exception ignored) {
            }
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Exception ignored) {
            }

            if (!ok) {
                try {
                    dest.delete();
                } catch (Exception ignored) {
                }
            }
        }

        if (!ok) {
            return;
        }

        String name = dest.getName();
        if (TextUtils.isEmpty(name)) {
            name = finalName;
        }

        String rel = "inbox/" + name;
        db.upsert(
                "file:" + rel,
                "file",
                name,
                rel,
                dest.length(),
                dest.lastModified(),
                null,
                "ok"
        );

        statusView.setText("已复制：" + dest.getUri());
        refreshUi();
    }

    private void rebuildIndex() {
        String mode = currentMode();

        if ("NONE".equals(mode)) {
            statusView.setText("失败：无权限，不能重建索引。");
            return;
        }

        Set<String> seen = new HashSet<>();

        try {
            if ("PUBLIC".equals(mode)) {
                File vault = publicVault();
                if (!vault.exists() && !vault.mkdirs()) {
                    statusView.setText(
                            "失败：不能创建 " + vault.getAbsolutePath()
                                    + "（权限被拒或空间不足）"
                    );
                    return;
                }
                scanPublic(vault, vault, seen);
            } else {
                String saf = prefs.getString(PREF_SAF, "");
                DocumentFile tree = DocumentFile.fromTreeUri(this, Uri.parse(saf));
                if (tree == null || !tree.exists()) {
                    statusView.setText("失败：SAF 目录不存在或授权失效。");
                    return;
                }
                scanSaf(tree, "", seen);
            }

            db.markMissingExcept(seen);
            statusView.setText("重建完成：扫描到 " + seen.size() + " 个文件。");
            refreshUi();
        } catch (Exception e) {
            statusView.setText("失败：重建索引：" + e.getMessage());
        }
    }

    private void scanPublic(File root, File dir, Set<String> seen) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }

        for (File child : children) {
            if (child.isDirectory()) {
                scanPublic(root, child, seen);
            } else {
                String rel = relativePath(root, child);
                seen.add(rel);

                String status = child.canRead() ? "ok" : "unreadable";
                db.upsert(
                        "file:" + rel,
                        "file",
                        child.getName(),
                        rel,
                        child.length(),
                        child.lastModified(),
                        null,
                        status
                );
            }
        }
    }

    private String relativePath(File root, File file) {
        String rootPath = root.getAbsolutePath();
        String filePath = file.getAbsolutePath();

        if (filePath.startsWith(rootPath)) {
            String rel = filePath.substring(rootPath.length());
            if (rel.startsWith(File.separator)) {
                rel = rel.substring(1);
            }
            return rel.replace(File.separatorChar, '/');
        }
        return file.getName();
    }

    private void scanSaf(DocumentFile dir, String prefix, Set<String> seen) {
        DocumentFile[] children = dir.listFiles();
        if (children == null) {
            return;
        }

        for (DocumentFile child : children) {
            String name = child.getName();
            if (name == null) {
                name = "(无文件名)";
            }

            String rel = TextUtils.isEmpty(prefix) ? name : prefix + "/" + name;

            if (child.isDirectory()) {
                scanSaf(child, rel, seen);
            } else if (child.isFile()) {
                seen.add(rel);

                String status = child.canRead() ? "ok" : "unreadable";
                db.upsert(
                        "file:" + rel,
                        "file",
                        name,
                        rel,
                        child.length(),
                        child.lastModified(),
                        null,
                        status
                );
            }
        }
    }
}