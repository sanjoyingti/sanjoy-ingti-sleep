import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Does things to the SIM of the virtual phone that take root:
 *
 *     app_process / SimTool power [subscription id] [true or false]
 *     app_process / SimTool card [subscription id] [0 for off, 1 for on]
 *     app_process / SimTool name [subscription id] [name]
 */
public class SimTool {
    public static void main(String[] args) throws Exception {
        if (args[0].equals("card")) {
            card(Integer.parseInt(args[2]));
            return;
        }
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

    /** Takes the power from the card in the first slot, so that Android does not list the SIM any more. */
    private static void card(int state) throws Exception {
        Object service = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, "phone");
        Object phone = Class.forName("com.android.internal.telephony.ITelephony$Stub")
            .getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, service);
        for (Method method : Class.forName("com.android.internal.telephony.ITelephony").getMethods()) {
            if (!method.getName().startsWith("setSimPowerStateForSlot")) continue;
            Object[] given = new Object[method.getParameterCount()];
            given[0] = 0;
            given[1] = state;
            try {
                method.invoke(phone, given);
                System.out.println("done: " + method.getName());
            } catch (InvocationTargetException problem) {
                System.out.println("refused: " + problem.getCause());
            }
            return;
        }
        System.out.println("this Android has no such way");
    }
}
