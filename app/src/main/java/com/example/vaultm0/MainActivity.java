package com.example.vaultm0;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_SAF = 2001;
    private static final int REQ_BASIC_STORAGE = 2002;
    private static final int REQ_PICK_FILE = 2003;
    private static final int REQ_EDIT_NOTE = 2004;

    private static final String PREF_SAF = "saf_uri";
    private static final String TEST_TEXT = "M0 公共目录测试文件\n";

    private TextView rootView;
    private TextView honestyView;
    private TextView statusView;
    private EditText searchInput;
    private Spinner categorySpinner;
    private Spinner tagSpinner;
    private ListView listView;
    private ArrayAdapter<VaultDb.Entry> adapter;
    private ArrayAdapter<String> tagAdapter;

    private SharedPreferences prefs;
    private VaultDb db;

    private static final String[] CATEGORY_VALUES = {
            "all", "image", "video", "audio", "document", "other"
    };

    private static final String[] CATEGORY_LABELS = {
            "分类：全部",
            "分类：图片",
            "分类：视频",
            "分类：音频",
            "分类：文档",
            "分类：其它"
    };

    private String currentCategory = "all";
    private String currentTag = "all";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences("vault_m0", MODE_PRIVATE);
        db = new VaultDb(this);

        buildUi();

        try {
            db.ensureFtsChecked();
        } catch (Exception e) {
            String msg = "FTS 检查失败：";
            msg += e.getClass().getSimpleName();
            msg += ": " + e.getMessage();
            statusView.setText(msg);
        }

        initListeners();
        safeRefreshTagsSpinner();
        safeRefreshUi();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);

        rootView = new TextView(this);
        rootView.setTextSize(14);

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

        Button newNote = new Button(this);
        newNote.setText("新建笔记");
        newNote.setOnClickListener(v -> newNote());

        Button rebuild = new Button(this);
        rebuild.setText("按公共目录重建索引");
        rebuild.setOnClickListener(v -> rebuildIndex());

        searchInput = new EditText(this);
        searchInput.setHint("搜索：文件名 / 路径 / 标签 / 文本内容");

        categorySpinner = new Spinner(this);
        ArrayAdapter<String> catAdapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                CATEGORY_LABELS
        );
        catAdapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item
        );
        categorySpinner.setAdapter(catAdapter);

        tagSpinner = new Spinner(this);
        tagAdapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                new ArrayList<>()
        );
        tagAdapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item
        );
        tagSpinner.setAdapter(tagAdapter);

        honestyView = new TextView(this);
        honestyView.setTextSize(13);
        honestyView.setPadding(0, 8, 0, 8);

        statusView = new TextView(this);
        statusView.setTextSize(13);
        statusView.setPadding(0, 8, 0, 8);

        listView = new ListView(this);
        adapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_list_item_1
        );
        listView.setAdapter(adapter);

        ScrollView bottomScroll = new ScrollView(this);
        bottomScroll.addView(listView);

        root.addView(rootView);
        root.addView(allFiles);
        root.addView(chooseSaf);
        root.addView(putTest);
        root.addView(pickFile);
        root.addView(newNote);
        root.addView(rebuild);
        root.addView(searchInput);
        root.addView(categorySpinner);
        root.addView(tagSpinner);
        root.addView(honestyView);
        root.addView(statusView);

        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1
                );
        root.addView(bottomScroll, lp);

        setContentView(root);
    }

    private void initListeners() {
        searchInput.addTextChangedListener(new TextWatcher() {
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
                safeRefreshListAndHonesty();
            }
        });

        categorySpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent,
                            android.view.View view,
                            int position,
                            long id
                    ) {
                        currentCategory = CATEGORY_VALUES[position];
                        safeRefreshListAndHonesty();
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {
                    }
                }
        );

        tagSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent,
                            android.view.View view,
                            int position,
                            long id
                    ) {
                        String label = null;
                        if (position < tagAdapter.getCount()) {
                            label = tagAdapter.getItem(position);
                        }
                        if (label == null
                                || "标签：全部".equals(label)) {
                            currentTag = "all";
                        } else if (label.startsWith("标签：")) {
                            currentTag = label.substring(3);
                        } else {
                            currentTag = label;
                        }
                        safeRefreshListAndHonesty();
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {
                    }
                }
        );

        listView.setOnItemClickListener((parent, view, position, id) -> {
            VaultDb.Entry entry = adapter.getItem(position);
            if (entry != null) {
                onEntryClicked(entry);
            }
        });

        listView.setOnItemLongClickListener(
                (parent, view, position, id) -> {
                    VaultDb.Entry entry =
                            adapter.getItem(position);
                    if (entry != null) {
                        entryDialog(entry);
                    }
                    return true;
                }
        );
    }

    private File publicVault() {
        File documents = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOCUMENTS
        );
        return new File(documents, "Vault");
    }

    private File publicNotesDir() {
        return new File(publicVault(), "notes");
    }

    private File publicNotesHistoryDir() {
        return new File(publicNotesDir(), ".history");
    }

    private boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return false;
    }

    private String currentMode() {
        if (hasAllFilesAccess()) return "PUBLIC";
        String saf = prefs.getString(PREF_SAF, "");
        if (!TextUtils.isEmpty(saf)) return "SAF";
        return "NONE";
    }

    private void safeRefreshTagsSpinner() {
        try {
            refreshTagsSpinner();
        } catch (Exception e) {
            if (statusView != null) {
                String msg = "刷新标签失败：";
                msg += e.getClass().getSimpleName();
                msg += ": " + e.getMessage();
                statusView.setText(msg);
            }
        }
    }

    private void safeRefreshUi() {
        try {
            refreshUi();
        } catch (Exception e) {
            if (statusView != null) {
                String msg = "刷新界面失败：";
                msg += e.getClass().getSimpleName();
                msg += ": " + e.getMessage();
                statusView.setText(msg);
            }
        }
    }

    private void safeRefreshListAndHonesty() {
        try {
            refreshList();
        } catch (Exception e) {
            if (statusView != null) {
                String msg = "搜索失败：";
                msg += e.getClass().getSimpleName();
                msg += ": " + e.getMessage();
                statusView.setText(msg);
            }
        }
        try {
            refreshHonesty();
        } catch (Exception ignored) {
        }
    }

    private void refreshUi() {
        String mode = currentMode();

        if ("PUBLIC".equals(mode)) {
            String msg = "当前根：所有文件访问\n";
            msg += publicVault().getAbsolutePath();
            rootView.setText(msg);
        } else if ("SAF".equals(mode)) {
            String msg = "当前根：SAF 降级\n";
            msg += prefs.getString(PREF_SAF, "");
            rootView.setText(msg);
        } else {
            String msg = "当前根：未授权\n";
            msg += "请允许所有文件访问，或改用选择文件夹。";
            rootView.setText(msg);
        }

        refreshHonesty();
        refreshList();
    }

    private void refreshHonesty() {
        int[] stats;
        try {
            stats = db.countStats();
        } catch (Exception e) {
            honestyView.setText(
                    "诚实度统计失败：" + e.getMessage()
            );
            return;
        }

        int total = stats[0];
        int ok = stats[1];
        int notOk = stats[2];
        int notIndexed = stats[3];

        StringBuilder sb = new StringBuilder();
        sb.append("条目总数：").append(total);
        sb.append(" | 可搜索(ok)：").append(ok);
        sb.append(" | 未索引(无全文)：").append(notIndexed);
        sb.append(" | 失效(missing/unreadable)：").append(notOk);

        boolean ftsAvail;
        String ftsErr;
        try {
            ftsAvail = db.isFtsAvailable();
            ftsErr = db.getFtsError();
        } catch (Exception e) {
            ftsAvail = false;
            ftsErr = e.getMessage();
        }

        if (!ftsAvail) {
            sb.append("\n注意：FTS5 不可用，");
            sb.append("已降级为 LIKE 搜索（仅文件名/路径/标签）。");
            if (!TextUtils.isEmpty(ftsErr)) {
                sb.append("原因：").append(ftsErr);
            }
        }

        if (!"PUBLIC".equals(currentMode())) {
            sb.append("\n注意：当前不是所有文件访问模式，");
            sb.append("仅扫描 SAF 授权根，其它位置未扫描。");
        }

        honestyView.setText(sb.toString());
    }

    private void refreshList() {
        String query = searchInput.getText().toString();
        List<VaultDb.Entry> list =
                db.search(query, currentCategory, currentTag);
        adapter.clear();
        adapter.addAll(list);
        adapter.notifyDataSetChanged();
    }

    private void refreshTagsSpinner() {
        List<String> labels = new ArrayList<>();
        labels.add("标签：全部");
        for (String t : db.getAllTags()) {
            labels.add("标签：" + t);
        }

        tagAdapter.clear();
        tagAdapter.addAll(labels);
        tagAdapter.notifyDataSetChanged();

        if (!labels.contains("标签：" + currentTag)) {
            currentTag = "all";
            tagSpinner.setSelection(0);
        }
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            String act =
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION;
            Intent i = new Intent(
                    act,
                    Uri.parse("package:" + getPackageName())
            );
            try {
                startActivity(i);
            } catch (Exception e) {
                String fallback =
                        Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION;
                startActivity(new Intent(fallback));
            }
            String msg = "请在系统设置中允许本应用访问所有文件，";
            msg += "然后返回本应用。";
            statusView.setText(msg);
        } else {
            requestPermissions(
                    new String[]{
                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                    },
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
            String msg = "失败：当前没有可用根。";
            msg += "先允许所有文件访问，或改用选择文件夹。";
            statusView.setText(msg);
            return;
        }

        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(i, REQ_PICK_FILE);
    }

    private void newNote() {
        if ("NONE".equals(currentMode())) {
            statusView.setText(
                    "失败：当前没有可用根，不能新建笔记。"
            );
            return;
        }
        noteNameDialog();
    }

    private void noteNameDialog() {
        EditText input = new EditText(this);
        input.setHint("输入笔记标题（不含扩展名）");

        new AlertDialog.Builder(this)
                .setTitle("新建笔记")
                .setView(input)
                .setPositiveButton("创建", (d, w) -> {
                    String raw = input.getText().toString().trim();
                    String safe = sanitizeFileName(raw);
                    if (TextUtils.isEmpty(safe)) {
                        safe = "note";
                    }
                    String name = safe + ".md";
                    try {
                        if ("PUBLIC".equals(currentMode())) {
                            createNotePublic(name);
                        } else {
                            createNoteSaf(name);
                        }
                    } catch (Exception e) {
                        String msg = "创建笔记失败：";
                        msg += e.getClass().getSimpleName();
                        msg += ": " + e.getMessage();
                        statusView.setText(msg);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String sanitizeFileName(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replace('/', '_');
        s = s.replace('\\', '_');
        s = s.replace(':', '_');
        s = s.replace('*', '_');
        s = s.replace('?', '_');
        s = s.replace('"', '_');
        s = s.replace('<', '_');
        s = s.replace('>', '_');
        s = s.replace('|', '_');
        if (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private void createNotePublic(String originalName) {
        File notes = publicNotesDir();
        if (!notes.exists() && !notes.mkdirs()) {
            String msg = "失败：不能创建目录 ";
            msg += notes.getAbsolutePath();
            msg += "（权限被拒或空间不足）";
            statusView.setText(msg);
            return;
        }
        String finalName = uniqueNameInDir(notes, originalName);
        File dest = new File(notes, finalName);
        try {
            FileOutputStream out = new FileOutputStream(dest);
            out.write("".getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Exception e) {
            statusView.setText(
                    "失败：创建笔记文件：" + e.getMessage()
            );
            return;
        }

        String rel = "notes/" + dest.getName();
        String content = "";
        try {
            db.upsertMeta(
                    "note:" + rel,
                    "note",
                    dest.getName(),
                    rel,
                    dest.length(),
                    dest.lastModified(),
                    null,
                    "ok",
                    "document",
                    0,
                    content
            );
        } catch (Exception e) {
            statusView.setText(
                    "笔记文件已创建，但入库失败：" + e.getMessage()
            );
        }

        openNoteEditor("note:" + rel, rel, dest.getName(), "");
    }

    private void createNoteSaf(String originalName) {
        String saf = prefs.getString(PREF_SAF, "");
        if (TextUtils.isEmpty(saf)) {
            statusView.setText("失败：没有 SAF 授权目录。");
            return;
        }
        DocumentFile tree = DocumentFile.fromTreeUri(
                this,
                Uri.parse(saf)
        );
        if (tree == null || !tree.exists()) {
            statusView.setText("失败：SAF 目录不存在或授权失效。");
            return;
        }

        DocumentFile notes = tree.findFile("notes");
        if (notes == null || !notes.isDirectory()) {
            notes = tree.createDirectory("notes");
        }
        if (notes == null) {
            statusView.setText("失败：不能创建 notes（权限被拒）。");
            return;
        }

        String finalName = uniqueNameInSaf(notes, originalName);
        DocumentFile dest = notes.createFile(
                "text/markdown",
                finalName
        );
        if (dest == null) {
            statusView.setText("失败：不能创建笔记文件（权限被拒）。");
            return;
        }

        try {
            OutputStream out = getContentResolver()
                    .openOutputStream(dest.getUri());
            if (out != null) {
                out.write("".getBytes(StandardCharsets.UTF_8));
                out.close();
            }
        } catch (Exception e) {
            statusView.setText(
                    "失败：初始化笔记文件：" + e.getMessage()
            );
            return;
        }

        String name = dest.getName();
        if (TextUtils.isEmpty(name)) name = finalName;
        String rel = "notes/" + name;

        try {
            db.upsertMeta(
                    "note:" + rel,
                    "note",
                    name,
                    rel,
                    dest.length(),
                    dest.lastModified(),
                    null,
                    "ok",
                    "document",
                    0,
                    ""
            );
        } catch (Exception e) {
            statusView.setText(
                    "笔记文件已创建，但入库失败：" + e.getMessage()
            );
        }

        openNoteEditor("note:" + rel, rel, name, "");
    }

    private String uniqueNameInDir(File dir, String original) {
        if (!new File(dir, original).exists()) return original;
        int dot = original.lastIndexOf('.');
        String base = dot > 0
                ? original.substring(0, dot)
                : original;
        String ext = dot > 0 ? original.substring(dot) : "";
        for (int n = 2; ; n++) {
            String candidate = base + " (" + n + ")" + ext;
            if (!new File(dir, candidate).exists()) {
                return candidate;
            }
        }
    }

    private String uniqueNameInSaf(
            DocumentFile dir,
            String original
    ) {
        if (dir.findFile(original) == null) return original;
        int dot = original.lastIndexOf('.');
        String base = dot > 0
                ? original.substring(0, dot)
                : original;
        String ext = dot > 0 ? original.substring(dot) : "";
        for (int n = 2; ; n++) {
            String candidate = base + " (" + n + ")" + ext;
            if (dir.findFile(candidate) == null) {
                return candidate;
            }
        }
    }

    private void openNoteEditor(
            String entryId,
            String relPath,
            String displayName,
            String initialContent
    ) {
        Intent i = new Intent(this, NoteEditorActivity.class);
        i.putExtra("entry_id", entryId);
        i.putExtra("rel_path", relPath);
        i.putExtra("display_name", displayName);
        i.putExtra("initial_content", initialContent);
        i.putExtra("mode", currentMode());
        i.putExtra("saf_uri", prefs.getString(PREF_SAF, ""));
        startActivityForResult(i, REQ_EDIT_NOTE);
    }

    private void onEntryClicked(VaultDb.Entry entry) {
        if ("note".equals(entry.type)) {
            String content = "";
            try {
                if ("PUBLIC".equals(currentMode())) {
                    File f = new File(publicVault(), entry.relPath);
                    content = readTextFromFile(f);
                } else {
                    DocumentFile tree = resolveSafTree();
                    if (tree != null) {
                        DocumentFile doc = resolveSafFile(
                                tree,
                                entry.relPath
                        );
                        if (doc != null) {
                            content = readTextFromUri(
                                    doc.getUri(),
                                    entry.displayName
                            );
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            openNoteEditor(
                    entry.id,
                    entry.relPath,
                    entry.displayName,
                    content
            );
            return;
        }
        openPreview(entry);
    }

    private void openPreview(VaultDb.Entry entry) {
        Intent i = new Intent(this, PreviewActivity.class);
        i.putExtra("entry_id", entry.id);
        i.putExtra("rel_path", entry.relPath);
        i.putExtra("display_name", entry.displayName);
        i.putExtra("status", entry.status);
        i.putExtra("mode", currentMode());
        i.putExtra("saf_uri", prefs.getString(PREF_SAF, ""));
        startActivity(i);
    }

    private DocumentFile resolveSafTree() {
        String saf = prefs.getString(PREF_SAF, "");
        if (TextUtils.isEmpty(saf)) return null;
        try {
            return DocumentFile.fromTreeUri(
                    this,
                    Uri.parse(saf)
            );
        } catch (Exception e) {
            return null;
        }
    }

    private DocumentFile resolveSafFile(
            DocumentFile tree,
            String relPath
    ) {
        if (tree == null || TextUtils.isEmpty(relPath)) {
            return null;
        }
        String[] parts = relPath.split("/");
        DocumentFile cur = tree;
        for (String part : parts) {
            if (TextUtils.isEmpty(part)) continue;
            cur = cur.findFile(part);
            if (cur == null) return null;
        }
        return cur;
    }

    private void openWithOtherAppForNote(
            String relPath,
            String displayName
    ) {
        try {
            if ("PUBLIC".equals(currentMode())) {
                File f = new File(publicVault(), relPath);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(
                        Uri.fromFile(f),
                        "text/markdown"
                );
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
            } else {
                DocumentFile tree = resolveSafTree();
                DocumentFile doc = resolveSafFile(tree, relPath);
                if (doc == null) {
                    statusView.setText(
                            "失败：找不到 SAF 文件：" + relPath
                    );
                    return;
                }
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(doc.getUri(), "text/markdown");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
            }
        } catch (Exception e) {
            statusView.setText(
                    "失败：用其它应用打开：" + e.getMessage()
            );
        }
    }

    private void openNoteEditorFromDialog(VaultDb.Entry entry) {
        String content = "";
        try {
            if ("PUBLIC".equals(currentMode())) {
                File f = new File(publicVault(), entry.relPath);
                content = readTextFromFile(f);
            } else {
                DocumentFile tree = resolveSafTree();
                DocumentFile doc = resolveSafFile(
                        tree,
                        entry.relPath
                );
                if (doc != null) {
                    content = readTextFromUri(
                            doc.getUri(),
                            entry.displayName
                    );
                }
            }
        } catch (Exception ignored) {
        }
        openNoteEditor(
                entry.id,
                entry.relPath,
                entry.displayName,
                content
        );
    }

    @Override
    protected void onActivityResult(
            int requestCode,
            int resultCode,
            Intent data
    ) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_SAF
                && resultCode == RESULT_OK
                && data != null) {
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
                statusView.setText(
                        "失败：保存 SAF 授权失败：" + e.getMessage()
                );
            }
            safeRefreshUi();
            return;
        }

        if (requestCode == REQ_PICK_FILE
                && resultCode == RESULT_OK
                && data != null) {
            Uri uri = data.getData();
            if (uri == null) {
                statusView.setText("失败：没有拿到文件 URI。");
                return;
            }
            try {
                copySelectedFile(uri);
            } catch (Exception e) {
                String msg = "失败：复制文件：";
                msg += e.getClass().getSimpleName();
                msg += ": " + e.getMessage();
                statusView.setText(msg);
            }
            return;
        }

        if (requestCode == REQ_EDIT_NOTE) {
            safeRefreshUi();
            return;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        safeRefreshUi();
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults
    ) {
        super.onRequestPermissionsResult(
                requestCode,
                permissions,
                grantResults
        );
        safeRefreshUi();
    }

    private void putTestFile() {
        String mode = currentMode();
        if ("PUBLIC".equals(mode)) {
            putTestPublic();
        } else if ("SAF".equals(mode)) {
            putTestSaf();
        } else {
            String msg = "失败：无权限。";
            msg += "先允许所有文件访问，或改用选择文件夹。";
            statusView.setText(msg);
        }
    }

    private void putTestPublic() {
        File vault = publicVault();
        File inbox = new File(vault, "inbox");

        if (!inbox.exists() && !inbox.mkdirs()) {
            String msg = "失败：不能创建目录 ";
            msg += inbox.getAbsolutePath();
            msg += "（权限被拒或空间不足）";
            statusView.setText(msg);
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
            String msg = "失败：写入 ";
            msg += test.getAbsolutePath();
            msg += "：" + e.getMessage();
            statusView.setText(msg);
        }
    }

    private void putTestSaf() {
        String saf = prefs.getString(PREF_SAF, "");
        if (TextUtils.isEmpty(saf)) {
            statusView.setText("失败：没有 SAF 授权目录。");
            return;
        }

        DocumentFile tree = resolveSafTree();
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
            OutputStream out = getContentResolver()
                    .openOutputStream(test.getUri());
            if (out == null) {
                statusView.setText("失败：打不开输出流：" + test.getUri());
                return;
            }
            out.write(TEST_TEXT.getBytes(StandardCharsets.UTF_8));
            out.close();
            statusView.setText("已写入：" + test.getUri());
            rebuildIndex();
        } catch (Exception e) {
            String msg = "失败：写入 " + test.getUri();
            msg += "：" + e.getMessage();
            statusView.setText(msg);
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
                int idx = c.getColumnIndex(
                        OpenableColumns.DISPLAY_NAME
                );
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (!TextUtils.isEmpty(n)) return n;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }

        String last = uri.getLastPathSegment();
        if (!TextUtils.isEmpty(last)) {
            int slash = last.lastIndexOf('/');
            if (slash >= 0) last = last.substring(slash + 1);
            int colon = last.lastIndexOf(':');
            if (colon >= 0) last = last.substring(colon + 1);
            if (!TextUtils.isEmpty(last)) return last;
        }
        return "selected-file";
    }

    private String uniquePublicName(File dir, String original) {
        if (!new File(dir, original).exists()) return original;

        int dot = original.lastIndexOf('.');
        String base = dot > 0 ? original.substring(0, dot) : original;
        String ext = dot > 0 ? original.substring(dot) : "";

        for (int n = 2; ; n++) {
            String candidate = base + " (" + n + ")" + ext;
            if (!new File(dir, candidate).exists()) return candidate;
        }
    }

    private String uniqueSafName(DocumentFile inbox, String original) {
        if (inbox.findFile(original) == null) return original;

        int dot = original.lastIndexOf('.');
        String base = dot > 0 ? original.substring(0, dot) : original;
        String ext = dot > 0 ? original.substring(dot) : "";

        for (int n = 2; ; n++) {
            String candidate = base + " (" + n + ")" + ext;
            if (inbox.findFile(candidate) == null) return candidate;
        }
    }

    private void copyToPublic(Uri sourceUri, String originalName) {
        File vault = publicVault();
        File inbox = new File(vault, "inbox");

        if (!inbox.exists() && !inbox.mkdirs()) {
            String msg = "失败：不能创建目录 ";
            msg += inbox.getAbsolutePath();
            msg += "（权限被拒或空间不足）";
            statusView.setText(msg);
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
                statusView.setText(
                        "失败：打不开来源文件（没有可读来源）。"
                );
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
            String msg = "失败：复制到 ";
            msg += dest.getAbsolutePath();
            msg += "：" + e.getMessage();
            statusView.setText(msg);
        } finally {
            try {
                if (out != null) out.close();
            } catch (Exception ignored) {
            }
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
            if (!ok && dest.exists()) dest.delete();
        }

        if (!ok) return;

        String rel = "inbox/" + dest.getName();
        String category = computeCategory(dest.getName());
        String content = readTextFromFile(dest);
        int contentIndexed = TextUtils.isEmpty(content) ? 0 : 1;

        try {
            db.upsertMeta(
                    "file:" + rel,
                    "file",
                    dest.getName(),
                    rel,
                    dest.length(),
                    dest.lastModified(),
                    null,
                    "ok",
                    category,
                    contentIndexed,
                    content
            );
        } catch (Exception e) {
            String msg = "已复制到 ";
            msg += dest.getAbsolutePath();
            msg += "，但入库失败：" + e.getMessage();
            statusView.setText(msg);
            safeRefreshUi();
            return;
        }

        statusView.setText("已复制：" + dest.getAbsolutePath());
        safeRefreshUi();
    }

    private void copyToSaf(Uri sourceUri, String originalName) {
        String saf = prefs.getString(PREF_SAF, "");
        if (TextUtils.isEmpty(saf)) {
            statusView.setText("失败：没有 SAF 授权目录。");
            return;
        }

        DocumentFile tree = resolveSafTree();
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
            String msg = "失败：不能创建目标文件 ";
            msg += finalName;
            msg += "（权限被拒或空间不足）。";
            statusView.setText(msg);
            return;
        }

        InputStream in = null;
        OutputStream out = null;
        boolean ok = false;

        try {
            in = getContentResolver().openInputStream(sourceUri);
            if (in == null) {
                statusView.setText(
                        "失败：打不开来源文件（没有可读来源）。"
                );
                return;
            }
            out = getContentResolver()
                    .openOutputStream(dest.getUri());
            if (out == null) {
                statusView.setText(
                        "失败：打不开目标输出流：" + dest.getUri()
                );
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
            String msg = "失败：复制到 " + dest.getUri();
            msg += "：" + e.getMessage();
            statusView.setText(msg);
        } finally {
            try {
                if (out != null) out.close();
            } catch (Exception ignored) {
            }
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
            if (!ok) {
                try {
                    dest.delete();
                } catch (Exception ignored) {
                }
            }
        }

        if (!ok) return;

        String name = dest.getName();
        if (TextUtils.isEmpty(name)) name = finalName;

        String rel = "inbox/" + name;
        String category = computeCategory(name);
        String content = readTextFromUri(dest.getUri(), name);
        int contentIndexed = TextUtils.isEmpty(content) ? 0 : 1;

        try {
            db.upsertMeta(
                    "file:" + rel,
                    "file",
                    name,
                    rel,
                    dest.length(),
                    dest.lastModified(),
                    null,
                    "ok",
                    category,
                    contentIndexed,
                    content
            );
        } catch (Exception e) {
            String msg = "已复制到 " + dest.getUri();
            msg += "，但入库失败：" + e.getMessage();
            statusView.setText(msg);
            safeRefreshUi();
            return;
        }

        statusView.setText("已复制：" + dest.getUri());
        safeRefreshUi();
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
                    String msg = "失败：不能创建 ";
                    msg += vault.getAbsolutePath();
                    msg += "（权限被拒或空间不足）";
                    statusView.setText(msg);
                    return;
                }
                scanPublic(vault, vault, seen);
            } else {
                DocumentFile tree = resolveSafTree();
                if (tree == null || !tree.exists()) {
                    statusView.setText(
                            "失败：SAF 目录不存在或授权失效。"
                    );
                    return;
                }
                scanSaf(tree, "", seen);
            }

            db.markMissingExcept(seen);
            String msg = "重建完成：扫描到 ";
            msg += seen.size();
            msg += " 个文件。";
            statusView.setText(msg);
            safeRefreshTagsSpinner();
            safeRefreshUi();
        } catch (Exception e) {
            statusView.setText("失败：重建索引：" + e.getMessage());
        }
    }

    private void scanPublic(File root, File dir, Set<String> seen) {
        File[] children = dir.listFiles();
        if (children == null) return;

        for (File child : children) {
            if (child.isDirectory()) {
                if (".history".equals(child.getName())) {
                    continue;
                }
                scanPublic(root, child, seen);
            } else {
                String rel = relativePath(root, child);
                seen.add(rel);

                String status = child.canRead() ? "ok" : "unreadable";
                String category = computeCategory(child.getName());
                String content = "ok".equals(status)
                        ? readTextFromFile(child)
                        : "";
                int contentIndexed =
                        TextUtils.isEmpty(content) ? 0 : 1;
                boolean isNote = rel.startsWith("notes/")
                        && rel.toLowerCase().endsWith(".md");
                String type = isNote ? "note" : "file";

                try {
                    db.upsertMeta(
                            type + ":" + rel,
                            type,
                            child.getName(),
                            rel,
                            child.length(),
                            child.lastModified(),
                            null,
                            status,
                            category,
                            contentIndexed,
                            content
                    );
                } catch (Exception ignored) {
                }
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

    private void scanSaf(
            DocumentFile dir,
            String prefix,
            Set<String> seen
    ) {
        DocumentFile[] children = dir.listFiles();
        if (children == null) return;

        for (DocumentFile child : children) {
            String name = child.getName();
            if (name == null) name = "(无文件名)";
            if (".history".equals(name)) {
                continue;
            }
            String rel = TextUtils.isEmpty(prefix)
                    ? name
                    : prefix + "/" + name;

            if (child.isDirectory()) {
                scanSaf(child, rel, seen);
            } else if (child.isFile()) {
                seen.add(rel);

                String status = child.canRead() ? "ok" : "unreadable";
                String category = computeCategory(name);
                String content = "ok".equals(status)
                        ? readTextFromUri(child.getUri(), name)
                        : "";
                int contentIndexed =
                        TextUtils.isEmpty(content) ? 0 : 1;
                boolean isNote = rel.startsWith("notes/")
                        && rel.toLowerCase().endsWith(".md");
                String type = isNote ? "note" : "file";

                try {
                    db.upsertMeta(
                            type + ":" + rel,
                            type,
                            name,
                            rel,
                            child.length(),
                            child.lastModified(),
                            null,
                            status,
                            category,
                            contentIndexed,
                            content
                    );
                } catch (Exception ignored) {
                }
            }
        }
    }

    private boolean isTextFileName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase();
        return lower.endsWith(".txt")
                || lower.endsWith(".md")
                || lower.endsWith(".csv")
                || lower.endsWith(".json")
                || lower.endsWith(".xml")
                || lower.endsWith(".log")
                || lower.endsWith(".ini")
                || lower.endsWith(".yaml")
                || lower.endsWith(".yml")
                || lower.endsWith(".html")
                || lower.endsWith(".htm")
                || lower.endsWith(".rtf");
    }

    private String readTextFromFile(File file) {
        if (!isTextFileName(file.getName())) return "";
        try (FileInputStream in = new FileInputStream(file)) {
            long len = file.length();
            int maxRead = (int) Math.min(65536, Math.max(0, len));
            byte[] buf = new byte[maxRead];
            int read = in.read(buf);
            if (read <= 0) return "";
            return new String(
                    buf,
                    0,
                    read,
                    StandardCharsets.UTF_8
            );
        } catch (Exception e) {
            return "";
        }
    }

    private String readTextFromUri(Uri uri, String name) {
        if (!isTextFileName(name)) return "";
        try (InputStream in =
                     getContentResolver().openInputStream(uri)) {
            if (in == null) return "";
            byte[] buf = new byte[65536];
            int read = in.read(buf);
            if (read <= 0) return "";
            return new String(
                    buf,
                    0,
                    read,
                    StandardCharsets.UTF_8
            );
        } catch (Exception e) {
            return "";
        }
    }

    private String computeCategory(String name) {
        if (name == null) return "other";
        String lower = name.toLowerCase();
        int dot = lower.lastIndexOf('.');
        String ext = dot > 0 ? lower.substring(dot + 1) : "";
        switch (ext) {
            case "jpg":
            case "jpeg":
            case "png":
            case "gif":
            case "bmp":
            case "webp":
            case "heic":
            case "heif":
                return "image";
            case "mp4":
            case "mov":
            case "avi":
            case "mkv":
            case "webm":
            case "3gp":
            case "m4v":
                return "video";
            case "mp3":
            case "wav":
            case "flac":
            case "m4a":
            case "ogg":
            case "aac":
            case "wma":
                return "audio";
            case "pdf":
            case "doc":
            case "docx":
            case "xls":
            case "xlsx":
            case "ppt":
            case "pptx":
            case "txt":
            case "md":
            case "csv":
            case "json":
            case "xml":
            case "html":
            case "htm":
            case "rtf":
                return "document";
            default:
                return "other";
        }
    }

    private void entryDialog(VaultDb.Entry entry) {
        StringBuilder sb = new StringBuilder();
        sb.append("文件名：").append(entry.displayName).append("\n");
        sb.append("相对路径：").append(entry.relPath).append("\n");
        sb.append("分类：").append(entry.category).append("\n");
        sb.append("标签：");
        sb.append(TextUtils.isEmpty(entry.tags)
                ? "（无）"
                : entry.tags);
        sb.append("\n");
        sb.append("大小：").append(entry.size).append(" B\n");
        sb.append("状态：").append(entry.status);
        String reason = VaultDb.statusReason(entry.status);
        if (!reason.isEmpty()) {
            sb.append(" ").append(reason);
        }

        AlertDialog.Builder b =
                new AlertDialog.Builder(this)
                        .setTitle(entry.displayName)
                        .setMessage(sb.toString())
                        .setPositiveButton(
                                "编辑标签",
                                (d, w) -> editTagsDialog(entry)
                        )
                        .setNeutralButton("复制路径", (d, w) -> {
                            ClipboardManager cm =
                                    (ClipboardManager)
                                            getSystemService(
                                                    CLIPBOARD_SERVICE
                                            );
                            if (cm != null) {
                                cm.setPrimaryClip(
                                        ClipData.newPlainText(
                                                "path",
                                                entry.relPath
                                        )
                                );
                                statusView.setText(
                                        "已复制路径：" + entry.relPath
                                );
                            }
                        })
                        .setNegativeButton("关闭", null);

        if ("note".equals(entry.type)) {
            b.setNeutralButton("编辑笔记", (d, w) -> {
                openNoteEditorFromDialog(entry);
            });
        } else {
            b.setNeutralButton("用其它应用打开", (d, w) -> {
                openWithOtherAppForEntry(entry);
            });
        }

        b.show();
    }

    private void openWithOtherAppForEntry(VaultDb.Entry entry) {
        try {
            if ("PUBLIC".equals(currentMode())) {
                File f = new File(publicVault(), entry.relPath);
                Intent i = new Intent(Intent.ACTION_VIEW);
                String mime = guessMime(entry.displayName);
                i.setDataAndType(Uri.fromFile(f), mime);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
            } else {
                DocumentFile tree = resolveSafTree();
                DocumentFile doc = resolveSafFile(
                        tree,
                        entry.relPath
                );
                if (doc == null) {
                    statusView.setText(
                            "失败：找不到 SAF 文件：" + entry.relPath
                    );
                    return;
                }
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(
                        doc.getUri(),
                        guessMime(entry.displayName)
                );
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
            }
        } catch (Exception e) {
            statusView.setText(
                    "失败：用其它应用打开：" + e.getMessage()
            );
        }
    }

    private String guessMime(String name) {
        if (name == null) return "application/octet-stream";
        String lower = name.toLowerCase();
        if (lower.endsWith(".md")) return "text/markdown";
        if (lower.endsWith(".txt")) return "text/plain";
        if (lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".mp4")) return "video/mp4";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        return "application/octet-stream";
    }

    private void editTagsDialog(VaultDb.Entry entry) {
        EditText input = new EditText(this);
        input.setText(entry.tags == null ? "" : entry.tags);
        input.setHint("逗号分隔，如：工作,重要");

        new AlertDialog.Builder(this)
                .setTitle("编辑标签：" + entry.displayName)
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    String newTags =
                            input.getText().toString().trim();
                    try {
                        db.updateTags(entry.id, newTags);
                        entry.tags = newTags;
                        statusView.setText(
                                "已更新标签：" + entry.displayName
                        );
                    } catch (Exception e) {
                        statusView.setText(
                                "更新标签失败：" + e.getMessage()
                        );
                    }
                    safeRefreshTagsSpinner();
                    safeRefreshListAndHonesty();
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
// CHECKSUM: 1060-33450
