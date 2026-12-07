package com.shijie.tv.update;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

public class UpdateFileProvider extends ContentProvider {
    public boolean onCreate() { return true; }

    public String getType(Uri uri) { return "application/vnd.android.package-archive"; }

    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("只允许读取更新文件");
        File file = resolve(uri);
        if (!file.isFile()) throw new FileNotFoundException("更新文件不存在");
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File file;
        try { file = resolve(uri); }
        catch (FileNotFoundException error) { return null; }
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(file.getName());
            else if (OpenableColumns.SIZE.equals(column)) row.add(file.length());
            else row.add(null);
        }
        return cursor;
    }

    public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException("只读 Provider"); }
    public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }

    private File resolve(Uri uri) throws FileNotFoundException {
        try {
            File directory = new File(getContext().getCacheDir(), "updates").getCanonicalFile();
            String segment = uri.getLastPathSegment();
            if (segment == null) throw new FileNotFoundException("无效更新地址");
            File file = new File(directory, new File(segment).getName()).getCanonicalFile();
            String prefix = directory.getPath() + File.separator;
            if (!file.getPath().startsWith(prefix)) throw new FileNotFoundException("无权访问该文件");
            return file;
        } catch (IOException error) {
            throw new FileNotFoundException(error.getMessage());
        }
    }
}
