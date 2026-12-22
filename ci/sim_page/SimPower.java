import java.lang.reflect.Method;

/** Switches a SIM of the virtual phone off or on, with root: app_process / SimPower [subscription id] [true or false] */
public class SimPower {
    public static void main(String[] args) throws Exception {
        Object service = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, "isub");
        Object sims = Class.forName("com.android.internal.telephony.ISub$Stub")
            .getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, service);
        for (Method method : Class.forName("com.android.internal.telephony.ISub").getMethods()) {
            if (method.getName().equals("setUiccApplicationsEnabled")) {
                method.invoke(sims, Boolean.parseBoolean(args[1]), Integer.parseInt(args[0]));
                System.out.println("done");
                return;
            }
        }
        System.out.println("this Android has no such call");
    }
}
