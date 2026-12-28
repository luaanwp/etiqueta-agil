package br.com.etiquetaagil;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Read-only provider for the single APK shared with Android's package installer. */
public final class UpdateApkProvider extends ContentProvider {
    static final String APK_MIME_TYPE = "application/vnd.android.package-archive";
    private static final String APK_NAME = "etiqueta-agil.apk";

    static Uri uri(Context context) {
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".update-apk")
                .appendPath(APK_NAME).build();
    }

    static File apkFile(Context context) throws IOException {
        File cacheDir = context.getCacheDir().getCanonicalFile();
        File expected = new File(cacheDir, "updates/" + APK_NAME);
        if (!expected.equals(expected.getCanonicalFile())) {
            throw new IOException("O caminho do arquivo de atualização é inválido.");
        }
        return expected;
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public String getType(Uri uri) {
        return uri(getContext()).equals(uri) ? APK_MIME_TYPE : null;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!uri(getContext()).equals(uri) || !"r".equals(mode)) {
            throw new FileNotFoundException("Arquivo de atualização inválido.");
        }
        try {
            File apk = apkFile(getContext());
            if (apk.isFile()) return ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException error) {
            throw new FileNotFoundException("Arquivo de atualização indisponível.");
        }
        throw new FileNotFoundException("Arquivo de atualização indisponível.");
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        if (!uri(getContext()).equals(uri)) throw new IllegalArgumentException("URI inválida.");
        String[] columns = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor result = new MatrixCursor(columns, 1);
        try {
            File apk = apkFile(getContext());
            if (!apk.isFile()) return result;
            Object[] values = new Object[columns.length];
            for (int index = 0; index < columns.length; index++) {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[index])) values[index] = APK_NAME;
                else if (OpenableColumns.SIZE.equals(columns[index])) values[index] = apk.length();
            }
            result.addRow(values);
        } catch (IOException error) {
            // An unavailable file is represented by an empty cursor.
        }
        return result;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
