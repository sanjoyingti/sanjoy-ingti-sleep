import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Looper;

/**
 * Asks Android for the connection for calls, the way a phone's calling service does, and tells which one
 * it gets. The virtual phone has no such service of its own.
 *
 *     su 1000 app_process / CallsNetwork [seconds]
 */
public class CallsNetwork {
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Class<?> threads = Class.forName("android.app.ActivityThread");
        Object thread = threads.getMethod("systemMain").invoke(null);
        Context context = (Context) threads.getMethod("getSystemContext").invoke(thread);
        ConnectivityManager networks = context.getSystemService(ConnectivityManager.class);

        networks.registerNetworkCallback(
            new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build(),
            new Teller("internet"));
        networks.requestNetwork(
            new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_IMS)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                .build(),
            new Teller("calls"));
        say("asked");
        Thread.sleep(1000L * Integer.parseInt(args[0]));
        System.exit(0);
    }

    private static void say(String text) {
        System.out.println(text);
        System.out.flush();
    }

    private static class Teller extends ConnectivityManager.NetworkCallback {
        private final String what;

        Teller(String what) {
            this.what = what;
        }

        @Override
        public void onAvailable(Network network) {
            say(what + " on " + network);
        }

        @Override
        public void onLost(Network network) {
            say(what + " lost " + network);
        }
    }
}
