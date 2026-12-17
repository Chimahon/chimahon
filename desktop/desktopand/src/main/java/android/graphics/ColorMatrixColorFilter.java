package android.graphics;

import java.util.Arrays;

/** Desktop Android runtime leaf: ColorMatrixColorFilter. */
public class ColorMatrixColorFilter extends ColorFilter {
    private final float[] matrix;

    public ColorMatrixColorFilter(float[] array) {
        this.matrix = array != null ? Arrays.copyOf(array, array.length) : new float[20];
    }

    public float[] getMatrix() {
        return Arrays.copyOf(matrix, matrix.length);
    }
}
