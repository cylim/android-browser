package app.jrny.browser.push;

import android.app.BroadcastOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Stands in for a UnifiedPush distributor app such as ntfy (PushTest). It is in the test APK, so
 * it runs as an app of its own, with its own user id, and Okapi talks to it as to any other app.
 * A registration that shares Okapi's identity gets the endpoint {@code https://push.okapi.test/<token>};
 * one that doesn't gets a failure, as a distributor refuses an app it can't name. It tells the
 * test what it was sent with {@link #SAW}, to Okapi's package, where the test listens.
 *
 * Written in Java: the test APK's own process has no Kotlin library.
 */
public class TestDistributor extends BroadcastReceiver {
    public static final String OKAPI = "app.jrny.browser";
    public static final String PACKAGE = "app.jrny.browser.test";
    public static final String SAW = "app.jrny.browser.test.DISTRIBUTOR_SAW";

    @Override
    public void onReceive(Context context, Intent intent) {
        String token = intent.getStringExtra("token");
        if (token == null) return;
        String from = getSentFromPackage();
        context.sendBroadcast(
            new Intent(SAW).setPackage(OKAPI)
                .putExtra("action", intent.getAction())
                .putExtra("token", token)
                .putExtra("from", from)
                .putExtra("vapid", intent.getStringExtra("vapid"))
        );
        if (!"org.unifiedpush.android.distributor.REGISTER".equals(intent.getAction())) return;
        Intent answer = OKAPI.equals(from)
            ? new Intent("org.unifiedpush.android.connector.NEW_ENDPOINT").putExtra("endpoint", "https://push.okapi.test/" + token)
            : new Intent("org.unifiedpush.android.connector.REGISTRATION_FAILED");
        // It names itself, so Okapi can check that its distributor answers.
        BroadcastOptions named = BroadcastOptions.makeBasic().setShareIdentityEnabled(true);
        context.sendBroadcast(answer.setPackage(OKAPI).putExtra("token", token), null, named.toBundle());
    }
}
