package app.jrny.browser.window;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Talks to Okapi's Custom Tabs service as androidx.browser does, with the protocol's own codes,
 * without the library. In Java, as the test APK's own process has no Kotlin library.
 */
public final class CustomTabsClient implements AutoCloseable {
    private static final String DESCRIPTOR = "android.support.customtabs.ICustomTabsService";
    private final IBinder service;
    private final ServiceConnection connection;
    private final Context context;

    private CustomTabsClient(IBinder service, ServiceConnection connection, Context context) {
        this.service = service;
        this.connection = connection;
        this.context = context;
    }

    private interface Writer {
        void write(Parcel data);
    }

    private int call(int code, Writer write) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            write.write(data);
            service.transact(code, data, reply, 0);
            reply.readException();
            return reply.dataAvail() > 0 ? reply.readInt() : 0;
        } catch (RemoteException e) {
            throw new RuntimeException(e);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public boolean warmup() {
        return call(2, data -> data.writeLong(0)) != 0;
    }

    public boolean newSession(IBinder callback) {
        return call(3, data -> data.writeStrongBinder(callback)) != 0;
    }

    /** "May launch": the caller asks the browser to load the page before it opens it. */
    public boolean mayLaunchUrl(IBinder callback, String url) {
        return call(4, data -> {
            data.writeStrongBinder(callback);
            data.writeInt(1);
            Uri.parse(url).writeToParcel(data, 0);
            data.writeInt(0);
            data.writeInt(-1);
        }) != 0;
    }

    /** Asks for a message channel to the page at the address. */
    public boolean requestPostMessageChannel(IBinder callback, String url) {
        return call(7, data -> {
            data.writeStrongBinder(callback);
            data.writeInt(1);
            Uri.parse(url).writeToParcel(data, 0);
        }) != 0;
    }

    @Override
    public void close() {
        context.unbindService(connection);
    }

    /** Binds Okapi's service. Call it off the main thread. */
    public static CustomTabsClient bind(Context context) {
        final IBinder[] bound = new IBinder[1];
        final CountDownLatch ready = new CountDownLatch(1);
        ServiceConnection connection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                bound[0] = service;
                ready.countDown();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
            }
        };
        Intent intent = new Intent("android.support.customtabs.action.CustomTabsService").setPackage(TestCustomTabClient.OKAPI);
        if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) throw new IllegalStateException("No Custom Tabs service");
        try {
            if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("The service didn't connect");
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        return new CustomTabsClient(bound[0], connection, context);
    }
}
