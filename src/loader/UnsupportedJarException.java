package loader;

/** Сигнал: jar требует стандартной модели загрузки, быстрый путь не применяется. */
public final class UnsupportedJarException extends Exception {
    public UnsupportedJarException(String message) {
        super(message);
    }
}
