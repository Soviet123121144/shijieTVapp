package com.shijie.tv.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.Episode;
import com.shijie.tv.model.PlaybackState;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class LibraryDatabase extends SQLiteOpenHelper {
    private static final int DATABASE_VERSION = 4;
    private static LibraryDatabase instance;

    public static synchronized LibraryDatabase get(Context context) {
        if (instance == null) instance = new LibraryDatabase(context.getApplicationContext());
        return instance;
    }

    private LibraryDatabase(Context context) { super(context, "library.db", null, DATABASE_VERSION); }

    public void onCreate(SQLiteDatabase db) {
        createMediaTable(db);
    }

    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE media RENAME TO media_legacy");
            createMediaTable(db);
            db.execSQL("INSERT INTO media (source_id, source_name, site_key, site_name, media_id, kind, name, pic, remarks, year, type, content, touched) "
                    + "SELECT '', '', site_key, '', media_id, kind, name, pic, remarks, year, type, content, touched FROM media_legacy");
            db.execSQL("DROP TABLE media_legacy");
        } else {
            if (oldVersion < 3) {
                db.execSQL("ALTER TABLE media ADD COLUMN play_from TEXT");
                db.execSQL("ALTER TABLE media ADD COLUMN play_url TEXT");
                db.execSQL("ALTER TABLE media ADD COLUMN headers TEXT");
            }
            if (oldVersion < 4) addPlaybackColumns(db);
        }
    }

    private static void createMediaTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE media (source_id TEXT NOT NULL, source_name TEXT, site_key TEXT NOT NULL, site_name TEXT, media_id TEXT NOT NULL, kind TEXT NOT NULL, name TEXT, pic TEXT, remarks TEXT, year TEXT, type TEXT, content TEXT, play_from TEXT, play_url TEXT, headers TEXT, play_flag TEXT, episode_id TEXT, episode_name TEXT, episode_index INTEGER DEFAULT 0, position_ms INTEGER DEFAULT 0, duration_ms INTEGER DEFAULT 0, touched INTEGER, PRIMARY KEY(source_id, site_key, media_id, kind))");
    }

    private static void addPlaybackColumns(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE media ADD COLUMN play_flag TEXT");
        db.execSQL("ALTER TABLE media ADD COLUMN episode_id TEXT");
        db.execSQL("ALTER TABLE media ADD COLUMN episode_name TEXT");
        db.execSQL("ALTER TABLE media ADD COLUMN episode_index INTEGER DEFAULT 0");
        db.execSQL("ALTER TABLE media ADD COLUMN position_ms INTEGER DEFAULT 0");
        db.execSQL("ALTER TABLE media ADD COLUMN duration_ms INTEGER DEFAULT 0");
    }

    public void addHistory(MediaEntry item) { put(item, "history"); }

    public PlaybackState playbackState(MediaEntry item) {
        PlaybackState state = new PlaybackState();
        String where = item.legacySource
                ? "(source_id=? OR source_id='') AND site_key=? AND media_id=? AND kind='history'"
                : "source_id=? AND site_key=? AND media_id=? AND kind='history'";
        Cursor cursor = getReadableDatabase().query("media",
                new String[]{"play_flag", "episode_id", "episode_name", "episode_index", "position_ms", "duration_ms"},
                where, new String[]{safe(item.sourceId), safe(item.siteKey), safe(item.id)},
                null, null, "touched DESC", "1");
        try {
            if (!cursor.moveToFirst()) return state;
            state.flag = column(cursor, "play_flag");
            state.episodeId = column(cursor, "episode_id");
            state.episodeName = column(cursor, "episode_name");
            state.episodeIndex = Math.max(0, cursor.getInt(cursor.getColumnIndexOrThrow("episode_index")));
            state.positionMs = Math.max(0L, cursor.getLong(cursor.getColumnIndexOrThrow("position_ms")));
            state.durationMs = Math.max(0L, cursor.getLong(cursor.getColumnIndexOrThrow("duration_ms")));
            return state;
        } finally { cursor.close(); }
    }

    public void savePlayback(MediaEntry item, String flag, Episode episode, int episodeIndex,
                             long positionMs, long durationMs) {
        if (item == null || episode == null) return;
        addHistory(item);
        long position = Math.max(0L, positionMs);
        long duration = Math.max(0L, durationMs);
        boolean completed = duration > 0L
                && (position >= duration * 95L / 100L || duration - position <= 90000L);
        ContentValues values = new ContentValues();
        values.put("play_flag", completed ? "" : safe(flag));
        values.put("episode_id", completed ? "" : safe(episode.id));
        values.put("episode_name", completed ? "" : safe(episode.name));
        values.put("episode_index", completed ? 0 : Math.max(0, episodeIndex));
        values.put("position_ms", completed || position < 5000L ? 0L : position);
        values.put("duration_ms", completed ? 0L : duration);
        values.put("touched", System.currentTimeMillis());
        getWritableDatabase().update("media", values,
                "source_id=? AND site_key=? AND media_id=? AND kind='history'",
                new String[]{safe(item.sourceId), safe(item.siteKey), safe(item.id)});
    }

    public boolean toggleFavorite(MediaEntry item) {
        SQLiteDatabase db = getWritableDatabase();
        if (contains(item, "favorite")) {
            String where = item.legacySource
                    ? "(source_id=? OR source_id='') AND site_key=? AND media_id=? AND kind='favorite'"
                    : "source_id=? AND site_key=? AND media_id=? AND kind='favorite'";
            db.delete("media", where, new String[]{safe(item.sourceId), item.siteKey, item.id});
            return false;
        }
        put(item, "favorite");
        return true;
    }

    public boolean isFavorite(MediaEntry item) { return contains(item, "favorite"); }

    public List<MediaEntry> list(String kind) {
        List<MediaEntry> result = new ArrayList<MediaEntry>();
        Cursor cursor = getReadableDatabase().query("media", null, "kind=?", new String[]{kind}, null, null, "touched DESC", "100");
        try {
            while (cursor.moveToNext()) {
                MediaEntry item = new MediaEntry();
                item.sourceId = safe(cursor.getString(cursor.getColumnIndexOrThrow("source_id")));
                item.legacySource = item.sourceId.length() == 0;
                item.sourceName = safe(cursor.getString(cursor.getColumnIndexOrThrow("source_name")));
                item.siteKey = safe(cursor.getString(cursor.getColumnIndexOrThrow("site_key")));
                item.siteName = safe(cursor.getString(cursor.getColumnIndexOrThrow("site_name")));
                item.id = safe(cursor.getString(cursor.getColumnIndexOrThrow("media_id")));
                item.name = safe(cursor.getString(cursor.getColumnIndexOrThrow("name")));
                item.pic = safe(cursor.getString(cursor.getColumnIndexOrThrow("pic")));
                item.remarks = safe(cursor.getString(cursor.getColumnIndexOrThrow("remarks")));
                item.year = safe(cursor.getString(cursor.getColumnIndexOrThrow("year")));
                item.type = safe(cursor.getString(cursor.getColumnIndexOrThrow("type")));
                item.content = safe(cursor.getString(cursor.getColumnIndexOrThrow("content")));
                item.playFrom = column(cursor, "play_from");
                item.playUrl = column(cursor, "play_url");
                String headers = column(cursor, "headers");
                if (headers.length() > 0) {
                    try {
                        JSONObject object = new JSONObject(headers);
                        java.util.Iterator<String> names = object.keys();
                        while (names.hasNext()) {
                            String name = names.next();
                            item.headers.put(name, object.optString(name, ""));
                        }
                    } catch (Exception ignored) { }
                }
                result.add(item);
            }
        } finally { cursor.close(); }
        return result;
    }

    private void put(MediaEntry item, String kind) {
        SQLiteDatabase db = getWritableDatabase();
        PlaybackState playback = "history".equals(kind) ? playbackState(item) : null;
        if (item.legacySource && safe(item.sourceId).length() > 0) {
            db.delete("media", "source_id='' AND site_key=? AND media_id=? AND kind=?",
                    new String[]{item.siteKey, item.id, kind});
        }
        ContentValues values = new ContentValues();
        values.put("source_id", safe(item.sourceId));
        values.put("source_name", item.sourceName);
        values.put("site_key", item.siteKey);
        values.put("site_name", item.siteName);
        values.put("media_id", item.id);
        values.put("kind", kind);
        values.put("name", item.name);
        values.put("pic", item.pic);
        values.put("remarks", item.remarks);
        values.put("year", item.year);
        values.put("type", item.type);
        values.put("content", item.content);
        values.put("play_from", item.playFrom);
        values.put("play_url", item.playUrl);
        JSONObject headers = new JSONObject();
        try {
            for (Map.Entry<String, String> header : item.headers.entrySet()) {
                headers.put(header.getKey(), header.getValue());
            }
        } catch (Exception ignored) { }
        values.put("headers", headers.toString());
        if (playback != null) {
            values.put("play_flag", playback.flag);
            values.put("episode_id", playback.episodeId);
            values.put("episode_name", playback.episodeName);
            values.put("episode_index", playback.episodeIndex);
            values.put("position_ms", playback.positionMs);
            values.put("duration_ms", playback.durationMs);
        }
        values.put("touched", System.currentTimeMillis());
        db.insertWithOnConflict("media", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private boolean contains(MediaEntry item, String kind) {
        String where = item.legacySource
                ? "(source_id=? OR source_id='') AND site_key=? AND media_id=? AND kind=?"
                : "source_id=? AND site_key=? AND media_id=? AND kind=?";
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT 1 FROM media WHERE " + where,
                new String[]{safe(item.sourceId), item.siteKey, item.id, kind});
        try { return cursor.moveToFirst(); }
        finally { cursor.close(); }
    }

    public int remove(List<MediaEntry> items, String kind) {
        if (items == null || items.isEmpty()) return 0;
        SQLiteDatabase db = getWritableDatabase();
        int removed = 0;
        db.beginTransaction();
        try {
            for (MediaEntry item : items) {
                String where = item.legacySource
                        ? "(source_id=? OR source_id='') AND site_key=? AND media_id=? AND kind=?"
                        : "source_id=? AND site_key=? AND media_id=? AND kind=?";
                removed += db.delete("media", where,
                        new String[]{safe(item.sourceId), item.siteKey, item.id, kind});
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        return removed;
    }

    private static String column(Cursor cursor, String name) {
        int index = cursor.getColumnIndex(name);
        return index < 0 ? "" : safe(cursor.getString(index));
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
