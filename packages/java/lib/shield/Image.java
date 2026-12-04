package shield;


/** PNG, JPEG or WebP image. Load it once, in start(), and use it in every screen. */
public final class Image {
    private static int last;
    final int number;

    /** Image already in memory. */
    public Image(byte[] file) {
        synchronized (Image.class) {
            number = ++last;
        }
        Link.ask(Link.PICTURE, Link.utf(String.valueOf(number)), file);
    }

    /** Image from the "assets" folder of the project. */
    public static Image load(String name) { return new Image(Files.asset(name)); }
}
