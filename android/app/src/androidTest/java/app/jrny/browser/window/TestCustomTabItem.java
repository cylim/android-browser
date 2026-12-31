package app.jrny.browser.window;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** The screen the Custom Tab client's menu item and button open. It tells the test what it was given. */
public class TestCustomTabItem extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent got = getIntent();
        sendBroadcast(new Intent(TestCustomTabClient.ACTION_ITEM).setPackage(TestCustomTabClient.OKAPI)
            .putExtra("data", got.getData() == null ? null : got.getData().toString()));
        finish();
    }
}
