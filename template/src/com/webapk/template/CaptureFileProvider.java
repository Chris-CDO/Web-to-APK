package com.webapk.template;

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

/** Shares only the temporary camera image with the selected camera app. */
public final class CaptureFileProvider extends ContentProvider {
    private static final String PATH = "/camera.jpg";
    private static final String FILE_NAME = "webapk-camera.jpg";

    static Uri prepareCaptureUri(android.content.Context context) throws IOException {
        File file = captureFile(context);
        if (file.exists() && !file.delete()) throw new IOException("No se pudo preparar la foto");
        if (!file.createNewFile()) throw new IOException("No se pudo preparar la foto");
        return new Uri.Builder().scheme("content")
                .authority(context.getPackageName() + ".capture")
                .path(PATH)
                .build();
    }

    static boolean hasCapture(android.content.Context context) {
        return captureFile(context).length() > 0;
    }

    static void discardCapture(android.content.Context context) {
        File file = captureFile(context);
        if (file.exists()) file.delete();
    }

    private static File captureFile(android.content.Context context) {
        return new File(context.getCacheDir(), FILE_NAME);
    }

    private boolean isCaptureUri(Uri uri) {
        return uri != null && getContext() != null
                && (getContext().getPackageName() + ".capture").equals(uri.getAuthority())
                && PATH.equals(uri.getPath());
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return isCaptureUri(uri) ? "image/jpeg" : null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
                        String sortOrder) {
        if (!isCaptureUri(uri)) return null;
        String[] columns = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(columns);
        Object[] values = new Object[columns.length];
        File file = captureFile(getContext());
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) values[i] = FILE_NAME;
            else if (OpenableColumns.SIZE.equals(columns[i])) values[i] = file.length();
        }
        cursor.addRow(values);
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!isCaptureUri(uri)) throw new FileNotFoundException("URI no permitido");
        int flags;
        try {
            flags = ParcelFileDescriptor.parseMode(mode);
        } catch (IllegalArgumentException e) {
            throw new FileNotFoundException("Modo no permitido");
        }
        return ParcelFileDescriptor.open(captureFile(getContext()), flags);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        if (!isCaptureUri(uri)) return 0;
        File file = captureFile(getContext());
        return file.exists() && file.delete() ? 1 : 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
