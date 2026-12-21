package desktopand;

import android.content.Context;
import java.io.File;

/** Concrete desktop Context (product runtime leaf). */
public final class DesktopContext extends Context {
    public DesktopContext() { super(); }
    public DesktopContext(File baseDir) { super(baseDir); }
}
