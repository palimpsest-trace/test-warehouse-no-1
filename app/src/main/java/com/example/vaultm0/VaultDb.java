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

    private boolean ftsAvailable = false;
    private String ftsError = "";
    private boolean ftsChecked = false;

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
                "CREATE TABLE entries ("
                        + "id TEXT PRIMARY KEY,"
                        + "type TEXT NOT NULL,"
                        + "display_name TEXT NOT NULL,"
                        + "rel_path TEXT NOT NULL UNIQUE,"
                        + "size INTEGER NOT NULL,"
                        + "mtime INTEGER NOT NULL,"
                        + "sha256 TEXT,"
                        + "status TEXT NOT NULL,"
                        + "category TEXT DEFAULT 'other',"
                        + "tags TEXT DEFAULT '',"
                        + "content_indexed INTEGER DEFAULT 0"
                        + ")"
        );
        db.execSQL(
                "CREATE TABLE IF NOT EXISTS meta ("
                        + "key TEXT PRIMARY KEY, value TEXT)"
        );
    }

    @Override
    public void onUpgrade(
            SQLiteDatabase db,
            int oldVersion,
            int newVersion
    ) {
        if (oldVersion < 2) {
            try {
                db.execSQL(
                        "ALTER TABLE entries "
                                + "ADD COLUMN category "
                                + "TEXT DEFAULT 'other'"
                );
            } catch (Exception ignored) {
            }
            try {
                db.execSQL(
                        "ALTER TABLE entries "
                                + "ADD COLUMN tags TEXT DEFAULT ''"
                );
            } catch (Exception ignored) {
            }
            try {
                db.execSQL(
                        "ALTER TABLE entries "
                                + "ADD COLUMN content_indexed "
                                + "INTEGER DEFAULT 0"
                );
            } catch (Exception ignored) {
            }
            try {
                db.execSQL(
                        "CREATE TABLE IF NOT EXISTS meta ("
                                + "key TEXT PRIMARY KEY, value TEXT)"
                );
            } catch (Exception ignored) {
            }
        }
    }

    public synchronized void ensureFtsChecked() {
        if (ftsChecked) return;
        try {
            SQLiteDatabase db = getWritableDatabase();

            boolean exists = false;
            Cursor c = db.rawQuery(
                    "SELECT name FROM sqlite_master "
                            + "WHERE type='table' "
                            + "AND name='entries_fts'",
                    null
            );
            try {
                exists = c.moveToFirst();
            } finally {
                c.close();
            }

            if (!exists) {
                try {
                    db.execSQL(
                            "CREATE VIRTUAL TABLE entries_fts "
                                    + "USING fts5("
                                    + "entry_id UNINDEXED,"
                                    + "display_name,"
                                    + "rel_path,"
                                    + "tags,"
                                    + "content,"
                                    + "tokenize='unicode61'"
                                    + ")"
                    );
                    ftsAvailable = true;
                    ftsError = "";
                    writeMeta(db, "fts_available", "1");
                    writeMeta(db, "fts_error", "");
                } catch (Exception e) {
                    ftsAvailable = false;
                    ftsError = e.getClass().getSimpleName()
                            + ": " + e.getMessage();
                    writeMeta(db, "fts_available", "0");
                    writeMeta(db, "fts_error", ftsError);
                }
            } else {
                String avail = readMeta(db, "fts_available");
                ftsAvailable = "1".equals(avail);
                String err = readMeta(db, "fts_error");
                ftsError = err == null ? "" : err;
            }

            ftsChecked = true;
        } catch (Exception e) {
            ftsAvailable = false;
            ftsError = "DB 检查失败："
                    + e.getClass().getSimpleName()
                    + ": " + e.getMessage();
        }
    }

    private synchronized void markFtsBroken(String error) {
        ftsAvailable = false;
        ftsError = error == null ? "" : error;
        try {
            SQLiteDatabase db = getWritableDatabase();
            writeMeta(db, "fts_available", "0");
            writeMeta(db, "fts_error", ftsError);
        } catch (Exception ignored) {
        }
    }

    public boolean isFtsAvailable() {
        ensureFtsChecked();
        return ftsAvailable;
    }

    public String getFtsError() {
        ensureFtsChecked();
        return ftsError == null ? "" : ftsError;
    }

    private void writeMeta(
            SQLiteDatabase db,
            String key,
            String value
    ) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("key", key);
            cv.put("value", value);
            db.insertWithOnConflict(
                    "meta",
                    null,
                    cv,
                    SQLiteDatabase.CONFLICT_REPLACE
            );
        } catch (Exception ignored) {
        }
    }

    private String readMeta(SQLiteDatabase db, String key) {
        try {
            Cursor c = db.rawQuery(
                    "SELECT value FROM meta WHERE key=?",
                    new String[]{key}
            );
            try {
                if (c.moveToFirst()) return c.getString(0);
            } finally {
                c.close();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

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
        ensureFtsChecked();
        SQLiteDatabase db = getWritableDatabase();

        String existingTags = "";
        try {
            Cursor c = db.query(
                    "entries",
                    new String[]{"tags"},
                    "id=?",
                    new String[]{id},
                    null,
                    null,
                    null
            );
            try {
                if (c.moveToFirst()) {
                    String t = c.getString(0);
                    if (t != null) existingTags = t;
                }
            } finally {
                c.close();
            }
        } catch (Exception ignored) {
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

        db.insertWithOnConflict(
                "entries",
                null,
                cv,
                SQLiteDatabase.CONFLICT_REPLACE
        );

        if (ftsAvailable) {
            try {
                db.execSQL(
                        "DELETE FROM entries_fts WHERE entry_id = ?",
                        new Object[]{id}
                );
                db.execSQL(
                        "INSERT INTO entries_fts("
                                + "entry_id, display_name, "
                                + "rel_path, tags, content) "
                                + "VALUES(?, ?, ?, ?, ?)",
                        new Object[]{
                                id,
                                displayName == null ? "" : displayName,
                                relPath == null ? "" : relPath,
                                existingTags,
                                content == null ? "" : content
                        }
                );
            } catch (Exception e) {
                markFtsBroken(
                        "FTS 更新失败："
                                + e.getClass().getSimpleName()
                                + ": " + e.getMessage()
                );
            }
        }
    }

    public void updateTags(String id, String tags) {
        ensureFtsChecked();
        SQLiteDatabase db = getWritableDatabase();

        ContentValues cv = new ContentValues();
        cv.put("tags", tags == null ? "" : tags);
        db.update("entries", cv, "id=?", new String[]{id});

        if (ftsAvailable) {
            try {
                String displayName = "";
                String relPath = "";
                String content = "";

                Cursor c = db.query(
                        "entries",
                        new String[]{"display_name", "rel_path"},
                        "id=?",
                        new String[]{id},
                        null,
                        null,
                        null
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
                        "SELECT content FROM entries_fts "
                                + "WHERE entry_id = ?",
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

                db.execSQL(
                        "DELETE FROM entries_fts WHERE entry_id = ?",
                        new Object[]{id}
                );
                db.execSQL(
                        "INSERT INTO entries_fts("
                                + "entry_id, display_name, "
                                + "rel_path, tags, content) "
                                + "VALUES(?, ?, ?, ?, ?)",
                        new Object[]{
                                id,
                                displayName == null ? "" : displayName,
                                relPath == null ? "" : relPath,
                                tags == null ? "" : tags,
                                content == null ? "" : content
                        }
                );
            } catch (Exception e) {
                markFtsBroken(
                        "FTS 更新失败："
                                + e.getClass().getSimpleName()
                                + ": " + e.getMessage()
                );
            }
        }
    }

    public void markMissingExcept(Set<String> seenRelPaths) {
        ensureFtsChecked();
        SQLiteDatabase db = getWritableDatabase();
        try {
            Cursor c = db.query(
                    "entries",
                    new String[]{"rel_path"},
                    "type=?",
                    new String[]{"file"},
                    null,
                    null,
                    null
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
        } catch (Exception ignored) {
        }
    }

    public List<Entry> search(
            String query,
            String category,
            String tag
    ) {
        ensureFtsChecked();

        if (ftsAvailable && !TextUtils.isEmpty(query)) {
            try {
                List<Entry> r = searchWithFts(query, category, tag);
                if (r != null) {
                    return r;
                }
            } catch (Exception e) {
                markFtsBroken(
                        "FTS 查询失败："
                                + e.getClass().getSimpleName()
                                + ": " + e.getMessage()
                );
            }
        }

        try {
            return searchWithLike(query, category, tag);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private List<Entry> searchWithFts(
            String query,
            String category,
            String tag
    ) {
        String ftsQuery = buildFtsQuery(query);
        if (ftsQuery == null) {
            return null;
        }

        SQLiteDatabase db = getReadableDatabase();
        List<Entry> result = new ArrayList<>();

        StringBuilder sql = new StringBuilder();
        sql.append(
                "SELECT e.id, e.type, e.display_name, "
                        + "e.rel_path, e.size, e.mtime, "
                        + "e.sha256, e.status, e.category, "
                        + "e.tags, e.content_indexed "
        );
        sql.append("FROM entries e ");
        sql.append(
                "INNER JOIN ("
                        + "SELECT entry_id FROM entries_fts "
                        + "WHERE entries_fts MATCH ?) f "
        );
        sql.append("ON e.id = f.entry_id ");
        sql.append("WHERE 1=1 ");

        List<String> args = new ArrayList<>();
        args.add(ftsQuery);

        if (category != null && !"all".equals(category)) {
            sql.append("AND e.category = ? ");
            args.add(category);
        }
        if (tag != null && !"all".equals(tag)) {
            sql.append("AND e.tags LIKE ? ");
            args.add("%" + tag + "%");
        }

        sql.append("ORDER BY e.rel_path");

        Cursor c = db.rawQuery(
                sql.toString(),
                args.toArray(new String[0])
        );
        try {
            while (c.moveToNext()) {
                result.add(readEntry(c));
            }
        } finally {
            c.close();
        }

        return result;
    }

    private List<Entry> searchWithLike(
            String query,
            String category,
            String tag
    ) {
        SQLiteDatabase db = getReadableDatabase();
        List<Entry> result = new ArrayList<>();

        StringBuilder sql = new StringBuilder();
        sql.append(
                "SELECT e.id, e.type, e.display_name, "
                        + "e.rel_path, e.size, e.mtime, "
                        + "e.sha256, e.status, e.category, "
                        + "e.tags, e.content_indexed "
        );
        sql.append("FROM entries e WHERE 1=1 ");

        List<String> args = new ArrayList<>();

        if (!TextUtils.isEmpty(query)
                && !query.trim().isEmpty()) {
            String like = "%" + escapeLike(query.trim()) + "%";
            sql.append(
                    "AND (e.display_name LIKE ? ESCAPE '\\' "
            );
            sql.append(
                    "OR e.rel_path LIKE ? ESCAPE '\\' "
            );
            sql.append(
                    "OR e.tags LIKE ? ESCAPE '\\') "
            );
            args.add(like);
            args.add(like);
            args.add(like);
        }

        if (category != null && !"all".equals(category)) {
            sql.append("AND e.category = ? ");
            args.add(category);
        }
        if (tag != null && !"all".equals(tag)) {
            sql.append("AND e.tags LIKE ? ");
            args.add("%" + tag + "%");
        }

        sql.append("ORDER BY e.rel_path");

        Cursor c = db.rawQuery(
                sql.toString(),
                args.toArray(new String[0])
        );
        try {
            while (c.moveToNext()) {
                result.add(readEntry(c));
            }
        } finally {
            c.close();
        }

        return result;
    }

    private Entry readEntry(Cursor c) {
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
        return e;
    }

    private String escapeLike(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    public List<String> getAllTags() {
        ensureFtsChecked();
        List<String> all = new ArrayList<>();
        try {
            Cursor c = getReadableDatabase().query(
                    "entries",
                    new String[]{"tags"},
                    "tags IS NOT NULL AND tags != ''",
                    null,
                    null,
                    null,
                    null
            );
            try {
                while (c.moveToNext()) {
                    String tags = c.getString(0);
                    if (tags == null) continue;
                    for (String t : tags.split(",")) {
                        String trimmed = t.trim();
                        if (!trimmed.isEmpty()
                                && !all.contains(trimmed)) {
                            all.add(trimmed);
                        }
                    }
                }
            } finally {
                c.close();
            }
        } catch (Exception ignored) {
        }
        return all;
    }

    public int[] countStats() {
        ensureFtsChecked();
        int total = 0;
        int ok = 0;
        int notOk = 0;
        int notIndexed = 0;
        try {
            Cursor c = getReadableDatabase().rawQuery(
                    "SELECT status, content_indexed, COUNT(*) "
                            + "FROM entries "
                            + "GROUP BY status, content_indexed",
                    null
            );
            try {
                while (c.moveToNext()) {
                    String status = c.getString(0);
                    int contentIndexed = c.getInt(1);
                    int count = c.getInt(2);
                    total += count;
                    if ("ok".equals(status)) {
                        ok += count;
                        if (contentIndexed == 0 || !ftsAvailable) {
                            notIndexed += count;
                        }
                    } else {
                        notOk += count;
                    }
                }
            } finally {
                c.close();
            }
        } catch (Exception ignored) {
        }
        return new int[]{total, ok, notOk, notIndexed};
    }

    private String buildFtsQuery(String query) {
        if (TextUtils.isEmpty(query)) return null;
        String[] terms = query.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String term : terms) {
            if (term.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" AND ");
            sb.append("\"")
                    .append(term.replace("\"", "\"\""))
                    .append("\"");
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    public static String statusReason(String status) {
        if ("missing".equals(status)) return "（文件已不在）";
        if ("unreadable".equals(status)) {
            return "（权限被拒或无法读取）";
        }
        return "";
    }
}
// CHECKSUM: 583-18124
