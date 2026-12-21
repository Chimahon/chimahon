package android.util;

/** Desktop Android runtime leaf: Rational number carrier. */
public final class Rational {
    private final int numerator;
    private final int denominator;

    public Rational(int numerator, int denominator) {
        this.numerator = numerator;
        this.denominator = denominator;
    }

    public int getNumerator() { return numerator; }
    public int getDenominator() { return denominator; }
    public float toFloat() {
        return denominator == 0 ? 0f : (float) numerator / (float) denominator;
    }
    public double toDouble() {
        return denominator == 0 ? 0.0 : (double) numerator / (double) denominator;
    }
}
