package loader;

import java.nio.file.Path;
import java.util.List;

/**
 * Контракт загрузчика модуля. Оба варианта (эталон и наш) реализуют один и тот
 * же вызов: передаём jar, список имён классов и флаг инициализации.
 */
public interface ModuleLoader extends AutoCloseable {
    /** Имя режима: "standard", "fast" или "fast-par". */
    String name();

    LoadResult load(Path jar, List<String> classNames, boolean initialize) throws Exception;

    @Override
    void close() throws Exception;
}
