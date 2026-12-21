package android.graphics;

/** Desktop Android runtime leaf: Shader base class for Skia/Canvas Paint. */
public class Shader {
    public enum TileMode {
        CLAMP,
        REPEAT,
        MIRROR
    }

    private Matrix localMatrix;

    public boolean getLocalMatrix(Matrix localM) {
        if (localM == null) return false;
        if (localMatrix != null) {
            localM.set(localMatrix);
            return true;
        }
        localM.reset();
        return false;
    }

    public void setLocalMatrix(Matrix localM) {
        if (localM == null) {
            this.localMatrix = null;
        } else {
            Matrix copy = new Matrix();
            copy.set(localM);
            this.localMatrix = copy;
        }
    }
}
