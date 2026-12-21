package desktopand;

import android.app.Application;
import java.io.File;

/** Concrete desktop Application (product runtime leaf). */
public final class DesktopApplication extends Application {
    public DesktopApplication() { super(); }
    public DesktopApplication(File baseDir) { super(baseDir); }
}
