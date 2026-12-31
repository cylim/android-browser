package app.jrny.browser.window;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import java.util.ArrayList;

/**
 * Another app that opens a Custom Tab, for tests. It is in the test APK, so it runs as an app of
 * its own, with its own user id, as a mail or chat app would. It opens the Custom Tab for a result
 * and tells the test, by broadcast, what came back and what Okapi told its session.
 *
 * Written in Java: the test APK's own process has no Kotlin library.
 */
public class TestCustomTabClient extends Activity {
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_SESSION = "session";
    public static final String EXTRA_MORE = "more";
    public static final String ACTION_RESULT = "app.jrny.browser.test.CUSTOM_TAB_RESULT";
    public static final String ACTION_ITEM = "app.jrny.browser.test.CUSTOM_TAB_ITEM";
    public static final String SESSION = "android.support.customtabs.extra.SESSION";
    public static final String OKAPI = "app.jrny.browser";

    private final RecordingCallback callback = new RecordingCallback();
    private CustomTabsClient client;

    /** Opens the client, in its own task, as a person opening another app. */
    public static void start(Context context, String url, boolean withSession) {
        start(context, url, withSession, new Bundle());
    }

    /** As [start], with [more] Custom Tabs extras on the caller's intent. */
    public static void start(Context context, String url, boolean withSession, Bundle more) {
        context.startActivity(
            new Intent().setClassName(OKAPI + ".test", TestCustomTabClient.class.getName())
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_SESSION, withSession)
                .putExtra(EXTRA_MORE, more)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) return;
        String url = getIntent().getStringExtra(EXTRA_URL);
        boolean withSession = getIntent().getBooleanExtra(EXTRA_SESSION, false);
        new Thread(() -> {
            try {
                if (withSession) {
                    client = CustomTabsClient.bind(this);
                    client.newSession(callback);
                }
                runOnUiThread(() -> {
                    try {
                        open(url, withSession);
                    } catch (RuntimeException e) {
                        fail(e);
                    }
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> fail(e));
            }
        }).start();
    }

    /** The test hears what went wrong, instead of waiting for a Custom Tab. */
    private void fail(RuntimeException e) {
        sendBroadcast(new Intent(ACTION_RESULT).setPackage(OKAPI).putExtra("error", e.toString()));
        finish();
    }

    private Bundle item(String label, int request) {
        Bundle item = new Bundle();
        item.putString("android.support.customtabs.customaction.MENU_ITEM_TITLE", label);
        item.putString("android.support.customtabs.customaction.DESCRIPTION", label);
        item.putParcelable("android.support.customtabs.customaction.PENDING_INTENT",
            PendingIntent.getActivity(this, request, new Intent(this, TestCustomTabItem.class), PendingIntent.FLAG_MUTABLE));
        return item;
    }

    private void open(String url, boolean withSession) {
        Bundle extras = new Bundle();
        extras.putBinder(SESSION, withSession ? callback : null);
        extras.putInt("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFFFFEB3B);
        extras.putInt("android.support.customtabs.extra.TITLE_VISIBILITY", 1);
        ArrayList<Bundle> items = new ArrayList<>();
        items.add(item("Client item", 1));
        extras.putParcelableArrayList("android.support.customtabs.extra.MENU_ITEMS", items);
        Bundle button = item("Client action", 2);
        button.putParcelable("android.support.customtabs.customaction.ICON", Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888));
        extras.putBundle("android.support.customtabs.extra.ACTION_BUTTON_BUNDLE", button);
        Bundle more = getIntent().getBundleExtra(EXTRA_MORE);
        if (more != null) extras.putAll(more);
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(OKAPI).putExtras(extras);
        startActivityForResult(view, 1);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        String got = null;
        if (data != null) got = data.getData() != null ? data.getData().toString() : String.valueOf(data.getExtras());
        sendBroadcast(new Intent(ACTION_RESULT).setPackage(OKAPI)
            .putExtra("code", resultCode)
            .putExtra("data", got)
            .putExtra("calls", callback.calls.size())
            .putStringArrayListExtra("events", new ArrayList<>(callback.calls)));
        if (client != null) client.close();
        finish();
    }
}
