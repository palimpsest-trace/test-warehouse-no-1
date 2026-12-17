package com.example.vaultm0;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.Set;

public class VaultDb extends SQLiteOpenHelper {

    private static final String DB_NAME = "vault.db";
    private static final int DB_VERSION = 1;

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
                        "status TEXT NOT NULL" +
                        ")"
        );
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // M0 只有 v1，不做迁移。
    }

    public void upsert(
            String id,
            String type,
            String displayName,
            String relPath,
            long size,
            long mtime,
            String sha256,
            String status
    ) {
        ContentValues cv = new ContentValues();
        cv.put("id", id);
        cv.put("type", type);
        cv.put("display_name", displayName);
        cv.put("rel_path", relPath);
        cv.put("size", size);
        cv.put("mtime", mtime);
        cv.put("sha256", sha256);
        cv.put("status", status);

        getWritableDatabase().insertWithOnConflict(
                "entries",
                null,
                cv,
                SQLiteDatabase.CONFLICT_REPLACE
        );
    }

    public void markMissingExcept(Set<String> seenRelPaths) {
        SQLiteDatabase db = getWritableDatabase();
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
    }

    public String listText() {
        StringBuilder sb = new StringBuilder();

        Cursor c = getReadableDatabase().query(
                "entries",
                new String[]{"display_name", "rel_path", "size", "status"},
                null,
                null,
                null,
                null,
                "rel_path"
        );

        try {
            while (c.moveToNext()) {
                String name = c.getString(0);
                String rel = c.getString(1);
                long size = c.getLong(2);
                String status = c.getString(3);

                String reason = "";
                if ("missing".equals(status)) {
                    reason = "（文件已不在）";
                } else if ("unreadable".equals(status)) {
                    reason = "（权限被拒或无法读取）";
                }

                sb.append(name)
                        .append(" | ")
                        .append(size)
                        .append(" B | ")
                        .append(status)
                        .append(reason)
                        .append(" | ")
                        .append(rel)
                        .append("\n");
            }
        } finally {
            c.close();
        }

        return sb.length() == 0 ? "（空）" : sb.toString();
    }
}
