package app.jrny.browser.window;

import android.os.Binder;
import android.os.Parcel;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A Custom Tab caller's callback object, which a session is: it notes every call Okapi makes on
 * it. Okapi must make none.
 */
public class RecordingCallback extends Binder {
    public final List<Integer> calls = new CopyOnWriteArrayList<>();

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        if (code != INTERFACE_TRANSACTION) calls.add(code);
        return true;
    }
}
