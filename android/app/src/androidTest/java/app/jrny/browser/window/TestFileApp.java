package app.jrny.browser.window;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Base64;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * A file manager, for tests (LocalFileTest). It is in the test APK, so it runs as an app of its
 * own, with its own user id: its activity opens a file of its own provider in Okapi with a grant
 * to read that one file, as the Files app does when a person taps one.
 *
 * A file's address carries its bytes, as base64, and its type: the provider runs in this app's
 * process, which the test can't reach otherwise. Written in Java: that process has no Kotlin library.
 */
public class TestFileApp extends Activity {
    public static final String AUTHORITY = "app.jrny.browser.test.files";
    public static final String EXTRA_FILE = "file";

    /** The address of a file named [name] that holds [bytes], of [type]. */
    public static Uri fileOf(String name, String type, byte[] bytes) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(name)
            .appendQueryParameter("type", type)
            .appendQueryParameter("bytes", Base64.encodeToString(bytes, Base64.NO_WRAP | Base64.URL_SAFE))
            .build();
    }

    /** Opens [file] in Okapi from this app, in its own task, as a person tapping it in a file manager. */
    public static void open(Context context, Uri file) {
        context.startActivity(
            new Intent().setClassName("app.jrny.browser.test", TestFileApp.class.getName())
                .putExtra(EXTRA_FILE, file)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) return;
        Uri file = getIntent().getParcelableExtra(EXTRA_FILE);
        startActivity(
            new Intent(Intent.ACTION_VIEW).setDataAndType(file, file.getQueryParameter("type"))
                .setPackage("app.jrny.browser")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    /** The files of [TestFileApp], each made from its own address. */
    public static class Files extends ContentProvider {
        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public String getType(Uri uri) {
            return uri.getQueryParameter("type");
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            byte[] bytes = Base64.decode(uri.getQueryParameter("bytes"), Base64.NO_WRAP | Base64.URL_SAFE);
            File file = new File(getContext().getCacheDir(), Integer.toHexString(uri.hashCode()));
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
            } catch (IOException e) {
                throw new FileNotFoundException(e.toString());
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
            MatrixCursor cursor = new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME});
            cursor.addRow(new Object[] {uri.getLastPathSegment()});
            return cursor;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override
        public int delete(Uri uri, String selection, String[] selectionArgs) {
            return 0;
        }

        @Override
        public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
            return 0;
        }
    }
}
