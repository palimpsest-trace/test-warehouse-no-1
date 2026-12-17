package com.example.vaultm0;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class VaultDb extends SQLiteOpenHelper {

    private static final String DB_NAME = "vault.db";
    private static final int DB_VERSION = 2;

    public static class Entry {
        public String id;
        public String type;
        public String displayName;
        public String relPath;
        public long size;
        public long mtime;
        public String sha256;
        public String status;
        public String category;
        public String tags;
        public int contentIndexed;

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append(displayName);
            if (!"ok".equals(status)) {
                sb.append(" [").append(status).append("]");
            }
            sb.append("\n");
            sb.append(category == null ? "other" : category);
            if (!TextUtils.isEmpty(tags)) {
                sb.append(" | ").append(tags);
            }
            sb.append("\n").append(relPath);
            return sb.toString();
        }
    }

    public VaultDb(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE entries (" +
                        "id TEXT PRIMARY KEY," +
                        "type TEXT NOT NULL," +
                        "display_name TEXT NOT NULL," +
                        "rel_path TEXT NOT NULL UNIQUE," +
                        "size INTEGER NOT NULL," +
                        "mtime INTEGER NOT NULL," +
                        "sha256 TEXT," +
                        "status TEXT NOT NULL," +
                        "category TEXT DEFAULT 'other'," +
                        "tags TEXT DEFAULT ''," +
                        "content_indexed INTEGER DEFAULT 0" +
                        ")"
        );
        db.execSQL(
                "CREATE VIRTUAL TABLE entries_fts USING fts5(" +
                        "entry_id UNINDEXED," +
                        "display_name," +
                        "rel_path," +
                        "tags," +
                        "content," +
                        "tokenize='unicode61'" +
                        ")"
        );
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE entries ADD COLUMN category TEXT DEFAULT 'other'");
            db.execSQL("ALTER TABLE entries ADD COLUMN tags TEXT DEFAULT ''");
            db.execSQL("ALTER TABLE entries ADD COLUMN content_indexed INTEGER DEFAULT 0");
            db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS entries_fts USING fts5(" +
                            "entry_id UNINDEXED," +
                            "display_name," +
                            "rel_path," +
                            "tags," +
                            "content," +
                            "tokenize='unicode61'" +
                            ")"
            );
        }
    }

    /**
     * 扫描/重建索引时调用：更新元数据和内容索引，但保留现有 tags。
     */
    public void upsertMeta(
            String id,
            String type,
            String displayName,
            String relPath,
            long size,
            long mtime,
            String sha256,
            String status,
            String category,
            int contentIndexed,
            String content
    ) {
        SQLiteDatabase db = getWritableDatabase();

        String existingTags = "";
        Cursor c = db.query(
                "entries",
                new String[]{"tags"},
                "id=?",
                new String[]{id},
                null, null, null
        );
        try {
            if (c.moveToFirst()) {
                String t = c.getString(0);
                if (t != null) existingTags = t;
            }
        } finally {
            c.close();
        }

        ContentValues cv = new ContentValues();
        cv.put("id", id);
        cv.put("type", type);
        cv.put("display_name", displayName);
        cv.put("rel_path", relPath);
        cv.put("size", size);
        cv.put("mtime", mtime);
        cv.put("sha256", sha256);
        cv.put("status", status);
        cv.put("category", category);
        cv.put("tags", existingTags);
        cv.put("content_indexed", contentIndexed);

        db.insertWithOnConflict("entries", null, cv, SQLiteDatabase.CONFLICT_REPLACE);

        db.execSQL("DELETE FROM entries_fts WHERE entry_id = ?", new Object[]{id});
        db.execSQL(
                "INSERT INTO entries_fts(entry_id, display_name, rel_path, tags, content) " +
                        "VALUES(?, ?, ?, ?, ?)",
                new Object[]{
                        id,
                        displayName == null ? "" : displayName,
                        relPath == null ? "" : relPath,
                        existingTags,
                        content == null ? "" : content
                }
        );
    }

    public void updateTags(String id, String tags) {
        SQLiteDatabase db = getWritableDatabase();

        ContentValues cv = new ContentValues();
        cv.put("tags", tags == null ? "" : tags);
        db.update("entries", cv, "id=?", new String[]{id});

        String displayName = "";
        String relPath = "";
        String content = "";

        Cursor c = db.query(
                "entries",
                new String[]{"display_name", "rel_path"},
                "id=?",
                new String[]{id},
                null, null, null
        );
        try {
            if (c.moveToFirst()) {
                displayName = c.getString(0);
                relPath = c.getString(1);
            }
        } finally {
            c.close();
        }

        Cursor fc = db.rawQuery(
                "SELECT content FROM entries_fts WHERE entry_id = ?",
                new String[]{id}
        );
        try {
            if (fc.moveToFirst()) {
                String s = fc.getString(0);
                if (s != null) content = s;
            }
        } finally {
            fc.close();
        }

        db.execSQL("DELETE FROM entries_fts WHERE entry_id = ?", new Object[]{id});
        db.execSQL(
                "INSERT INTO entries_fts(entry_id, display_name, rel_path, tags, content) " +
                        "VALUES(?, ?, ?, ?, ?)",
                new Object[]{
                        id,
                        displayName == null ? "" : displayName,
                        relPath == null ? "" : relPath,
                        tags == null ? "" : tags,
                        content == null ? "" : content
                }
        );
    }

    public void markMissingExcept(Set<String> seenRelPaths) {
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.query(
                "entries",
                new String[]{"rel_path"},
                "type=?",
                new String[]{"file"},
                null, null, null
        );
        try {
            while (c.moveToNext()) {
                String rel = c.getString(0);
                if (!seenRelPaths.contains(rel)) {
                    ContentValues cv = new ContentValues();
                    cv.put("status", "missing");
                    db.update(
                            "entries",
                            cv,
                            "rel_path=? AND type=?",
                            new String[]{rel, "file"}
                    );
                }
            }
        } finally {
            c.close();
        }
    }

    public List<Entry> search(String query, String category, String tag) {
        List<Entry> result = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();

        StringBuilder sql = new StringBuilder();
        sql.append("SELECT e.id, e.type, e.display_name, e.rel_path, e.size, e.mtime, ");
        sql.append("e.sha256, e.status, e.category, e.tags, e.content_indexed ");
        sql.append("FROM entries e ");

        List<String> args = new ArrayList<>();

        String ftsQuery = buildFtsQuery(query);
        if (ftsQuery != null) {
            sql.append("INNER JOIN (SELECT entry_id FROM entries_fts WHERE entries_fts MATCH ?) f ");
            sql.append("ON e.id = f.entry_id ");
            args.add(ftsQuery);
        }

        sql.append("WHERE 1=1 ");
        if (category != null && !"all".equals(category)) {
            sql.append("AND e.category = ? ");
            args.add(category);
        }
        if (tag != null && !"all".equals(tag)) {
            sql.append("AND e.tags LIKE ? ");
            args.add("%" + tag + "%");
        }

        sql.append("ORDER BY e.rel_path");

        Cursor c = db.rawQuery(sql.toString(), args.toArray(new String[0]));

        try {
            while (c.moveToNext()) {
                Entry e = new Entry();
                e.id = c.getString(0);
                e.type = c.getString(1);
                e.displayName = c.getString(2);
                e.relPath = c.getString(3);
                e.size = c.getLong(4);
                e.mtime = c.getLong(5);
                e.sha256 = c.getString(6);
                e.status = c.getString(7);
                e.category = c.getString(8);
                e.tags = c.getString(9);
                e.contentIndexed = c.getInt(10);
                result.add(e);
            }
        } finally {
            c.close();
        }

        return result;
    }

    public List<String> getAllTags() {
        List<String> all = new ArrayList<>();
        Cursor c = getReadableDatabase().query(
                "entries",
                new String[]{"tags"},
                "tags IS NOT NULL AND tags != ''",
                null, null, null, null
        );
        try {
            while (c.moveToNext()) {
                String tags = c.getString(0);
                if (tags == null) continue;
                for (String t : tags.split(",")) {
                    String trimmed = t.trim();
                    if (!trimmed.isEmpty() && !all.contains(trimmed)) {
                        all.add(trimmed);
                    }
                }
            }
        } finally {
            c.close();
        }
        return all;
    }

    /**
     * 返回 {total, ok, notOk}。
     */
    public int[] countStats() {
        int total = 0, ok = 0, notOk = 0;
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT status, COUNT(*) FROM entries GROUP BY status", null
        );
        try {
            while (c.moveToNext()) {
                String status = c.getString(0);
                int count = c.getInt(1);
                total += count;
                if ("ok".equals(status)) ok += count;
                else notOk += count;
            }
        } finally {
            c.close();
        }
        return new int[]{total, ok, notOk};
    }

    private String buildFtsQuery(String query) {
        if (TextUtils.isEmpty(query)) return null;
        String[] terms = query.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String term : terms) {
            if (term.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" AND ");
            sb.append("\"").append(term.replace("\"", "\"\"")).append("\"");
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    public static String statusReason(String status) {
        if ("missing".equals(status)) return "（文件已不在）";
        if ("unreadable".equals(status)) return "（权限被拒或无法读取）";
        return "";
    }
}