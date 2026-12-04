package shield;

/** Receives what the person typed or chose. */
public interface Value<T> { void set(T value) throws Exception; }
