package android.os;

/** Minimal Parcel for the desktop runtime. */
public class Parcel {
    public static Parcel obtain() { return new Parcel(); }
    public void recycle() { }
    public int dataSize() { return 0; }
    public int dataPosition() { return 0; }
    public void setDataPosition(int pos) { }
    public void writeString(String s) { }
    public void writeInt(int v) { }
    public void writeLong(long v) { }
    public void writeByteArray(byte[] b) { }
    public String readString() { return null; }
    public int readInt() { return 0; }
    public long readLong() { return 0; }
    public byte[] createByteArray() { return new byte[0]; }
    public void writeParcelable(Parcelable p, int flags) { }
    public void writeSerializable(java.io.Serializable s) { }
    public <T> T readParcelable(ClassLoader loader) { return null; }
}
