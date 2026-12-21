package android.os;

import java.io.File;

/** Desktop Android runtime leaf: filesystem capacity metrics for DiskUtil. */
public class StatFs {
    private static final long BLOCK_SIZE = 4096L;
    private File target;

    public StatFs(String path) {
        restat(path);
    }

    public void restat(String path) {
        this.target = path != null ? new File(path) : new File(".");
    }

    public long getBlockSizeLong() { return BLOCK_SIZE; }
    public int getBlockSize() { return (int) BLOCK_SIZE; }
    public long getAvailableBytes() { return Math.max(0L, target.getUsableSpace()); }
    public long getFreeBytes() { return Math.max(0L, target.getFreeSpace()); }
    public long getTotalBytes() { return Math.max(0L, target.getTotalSpace()); }
    public long getAvailableBlocksLong() { return getAvailableBytes() / BLOCK_SIZE; }
    public int getAvailableBlocks() { return (int) Math.min(Integer.MAX_VALUE, getAvailableBlocksLong()); }
    public long getFreeBlocksLong() { return getFreeBytes() / BLOCK_SIZE; }
    public int getFreeBlocks() { return (int) Math.min(Integer.MAX_VALUE, getFreeBlocksLong()); }
    public long getBlockCountLong() { return getTotalBytes() / BLOCK_SIZE; }
    public int getBlockCount() { return (int) Math.min(Integer.MAX_VALUE, getBlockCountLong()); }
}
