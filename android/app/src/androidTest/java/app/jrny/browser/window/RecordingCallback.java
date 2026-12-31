package app.jrny.browser.window;

import android.os.Binder;
import android.os.Bundle;
import android.os.Parcel;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A Custom Tab caller's callback object, which a session is: it notes every call Okapi makes on
 * it. A navigation event is noted as "nav <event> <number of extras>"; any other call by its code.
 */
public class RecordingCallback extends Binder {
    public final List<String> calls = new CopyOnWriteArrayList<>();

    private static final int ON_NAVIGATION_EVENT = FIRST_CALL_TRANSACTION + 1;

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        if (code == INTERFACE_TRANSACTION) return true;
        if (code != ON_NAVIGATION_EVENT) {
            calls.add(String.valueOf(code));
            return true;
        }
        data.enforceInterface("android.support.customtabs.ICustomTabsCallback");
        int event = data.readInt();
        Bundle extras = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
        calls.add("nav " + event + " " + (extras == null ? -1 : extras.size()));
        return true;
    }
}
