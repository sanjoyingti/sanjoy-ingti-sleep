import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Does things to the SIM of the virtual phone that take root:
 *
 *     app_process / SimTool power [subscription id] [true or false]
 *     app_process / SimTool name [subscription id] [name]
 */
public class SimTool {
    public static void main(String[] args) throws Exception {
        Object service = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, "isub");
        Object sims = Class.forName("com.android.internal.telephony.ISub$Stub")
            .getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, service);
        int id = Integer.parseInt(args[1]);
        boolean power = args[0].equals("power");
        String wanted = power ? "setUiccApplicationsEnabled" : "setDisplayNameUsingSrc";
        for (Method method : Class.forName("com.android.internal.telephony.ISub").getMethods()) {
            if (!method.getName().equals(wanted)) continue;
            Object[] given = power
                ? new Object[] {Boolean.parseBoolean(args[2]), id}
                : new Object[] {args[2], id, 2 /* typed in by the user */};
            try {
                System.out.println("done: " + method.invoke(sims, given));
            } catch (InvocationTargetException problem) {
                System.out.println("refused: " + problem.getCause());
            }
            return;
        }
        System.out.println("this Android has no " + wanted);
    }
}
