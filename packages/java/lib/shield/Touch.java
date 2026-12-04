package shield;

/** A finger on a canvas. */
public final class Touch {
    public final double x, y;
    /** down: it just touched. up: it just left. Neither: it is moving. */
    public final boolean down, up;

    Touch(String kind, double x, double y) {
        this.x = x;
        this.y = y;
        down = kind.equals("down");
        up = kind.equals("up");
    }
}
