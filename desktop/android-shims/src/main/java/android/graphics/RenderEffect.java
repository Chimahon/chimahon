package android.graphics;

/** Desktop Android runtime leaf: RenderEffect carrier. */
public final class RenderEffect {
    private RenderEffect() { }

    public static RenderEffect createColorFilterEffect(ColorFilter colorFilter) {
        return new RenderEffect();
    }

    public static RenderEffect createColorFilterEffect(ColorFilter colorFilter, RenderEffect renderEffect) {
        return new RenderEffect();
    }

    public static RenderEffect createChainEffect(RenderEffect outer, RenderEffect inner) {
        return new RenderEffect();
    }
}
