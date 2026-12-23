import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.os.Looper;
import android.view.accessibility.AccessibilityManager;

/**
 * Names the apps that may press things on the screen now, asked for the way a payment app does it. Google
 * Pay does not let anyone pay while an app from outside the Play Store is among them.
 *
 *     app_process / PayCheck
 */
public class PayCheck {
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Class<?> threads = Class.forName("android.app.ActivityThread");
        Object thread = threads.getMethod("systemMain").invoke(null);
        Context context = (Context) threads.getMethod("getSystemContext").invoke(thread);
        for (AccessibilityServiceInfo info : context.getSystemService(AccessibilityManager.class)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            System.out.println("allowed: " + info.getId());
        }
        System.out.println("that is all");
        System.exit(0);
    }
}
