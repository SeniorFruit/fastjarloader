# План курсовой работы

**Тема:** Приложение для быстрой загрузки загружаемого модуля Java  
**Дисциплина:** Системное программирование  
**Специальность:** Программная инженерия, 3 курс  
**Статус:** планирование. Бюджет — 10 часов.  
**Язык:** Java. Среда разработки и способ запуска — IntelliJ IDEA (открыть папку как проект).

---

## 0. Ключевое решение по объёму

Реализуется **обычное Java-приложение с окном**, которое открывается и запускается в IDEA. От IDEA-плагина как такового (`plugin.xml`, `AnAction`, IntelliJ Platform SDK, `runIde`, sandbox) отказываемся: это отдельная инженерная задача на 6–10 часов, не влияющая на исследовательскую часть. В пояснительной записке описываем плагин как следующую итерацию.

Ничего из оцениваемого при этом не теряется: два загрузчика, метрики, сравнение, честный эксперимент и работающий интерфейс остаются в полном объёме.

**Gradle не используется.** IDEA компилирует проект без внешних зависимостей сама. Всё, что нужно для запуска, — папка `src` и классы с `main`.

---

## 1. Словарь терминов (для понимания, что именно исключено)

| Термин | Что это | Почему не используем |
|---|---|---|
| Gradle | Сборщик: по конфигурации скачивает зависимости, компилирует, упаковывает, запускает тесты | Проекту без внешних библиотек сборщик не нужен |
| `build.gradle` | Инструкции для сборщика | Нужен только для сборки плагина |
| `settings.gradle` | Список модулей проекта | Нужен только для сборки плагина |
| IntelliJ Platform SDK | Библиотеки классов самой IDEA, под которые компилируется плагин | Тяжёлая версионная зависимость, требует загрузки |
| `plugin.xml` | «Паспорт» плагина: идентификатор, версия, поддерживаемые версии IDEA, объявления действий | Плагина нет |
| `AnAction` | Класс из SDK, описывающий пункт меню/кнопку внутри IDEA | Заменён обычной кнопкой Swing |
| `DialogWrapper` | Готовый модальный диалог от IDE | Заменён `JFrame`/`JDialog` из JDK |
| `runIde` | Задача сборки: запустить отдельную копию IDEA с установленным плагином | Плагина нет |
| sandbox | Та отдельная копия IDEA со своими настройками, чтобы не повредить основную IDE | Плагина нет |

---

## 2. Постановка задачи

**Объект исследования:** загружаемый Java-модуль — jar-архив с набором `.class`-файлов.

**Предмет исследования:** время подготовки классов модуля к использованию.

**Цель:** сравнить стандартный загрузчик (эталон) и кастомный загрузчик (эксперимент) на одном и том же модуле, выявить источники накладных расходов и определить условия, при которых кастомный вариант быстрее.

**Что считается эталоном:** `java.net.URLClassLoader` с классической моделью parent-first делегирования.

**Что считается экспериментом:** собственный подкласс `ClassLoader`, в котором переписан поиск класса (`findClass`) и стратегия делегирования (`loadClass`).

**Важная оговорка для теории:** внутри IDEA плагинные классы грузит `PluginClassLoader`, который уже ищет сначала в своём classpath, имеет несколько родителей по графу зависимостей плагинов и внутренний кэш. Поэтому в работе явно различаем «классический `URLClassLoader` в изолированном стенде» и «платформенный загрузчик IDEA». Вопрос «почему в IDEA не так» закрывается отдельным разделом.

---

## 3. Теоретическая база (содержание пояснительной записки)

### 3.1 Что такое загрузка модуля

JVMS, глава 5: loading → linking (verification, preparation, resolution) → initialization. Различать фазы обязательно: иначе «ускорение загрузчика» легко подменить «отложенной инициализацией».

### 3.2 Что замедляет классический загрузчик

1. **Parent-first делегирование.** Каждый запрос проходит `findLoadedClass → parent.loadClass → findClass`. Поиск ресурса в classpath — O(число jar): `URLClassPath` перебирает URL по очереди, неудачные поиски переходят JNI-границу.
2. **Работа с jar.** Открытие `JarFile`, чтение central directory, распаковка entry, проверка подписей и sealed-пакетов, создание `ProtectionDomain`.
3. **Мелкие накладные расходы JDK.** В OpenJDK отдельно исправляли использование исключений как control flow в `URLClassLoader.findClass`: прирост 4–12% на бенчмарке `loadAll`.
4. **Синхронизация.** Подкласс `ClassLoader` без `registerAsParallelCapable()` удерживает лок на весь загрузчик; с регистрацией локи выдаются по имени класса. `URLClassLoader` в современных JDK уже parallel capable, поэтому выигрыш от параллелизма достижим только на батчевой загрузке пачки классов.
5. **Перегрузка `SystemDictionary`.** При создании очень большого числа загрузчиков бенчмарк деградирует: более 80% времени уходит в `Dictionary::find` (JDK-8057655). Отсюда требование свежего JVM на прогон.
6. **Специфика IDEA.** `PluginClassLoader` — не классический parent-first: сначала свой classpath, затем несколько родителей по зависимостям, плюс кэш и package-prefix изоляция.

### 3.3 Что значит «быстрая загрузка»

Рабочее определение:

```
T_подготовки = T_индекс + T_чтение_байткода + T_defineClass + T_resolve + T_init
```

Быстрая загрузка = уменьшение `T_индекс + T_чтение + T_defineClass` **при сохранении семантики**: тот же набор `Class<?>`, те же defining loaders, тот же порядок `<clinit>`. Фазы `T_resolve` и `T_init` измеряются отдельно и не «оптимизируются» за счёт изменения поведения.

### 3.4 Как ускоряем в этом проекте

1. Индекс `className → entry` строится один раз и переиспользуется между перезагрузками модуля. Именно повторная загрузка в одной сессии — честный мотив для индекса.
2. Child-first **только для префикса пакетов нашего модуля**, parent-first для остального (иначе модуль не увидит классы JDK).
3. Батчевое чтение jar последовательно в `byte[]`, затем `defineClass(name, bytes, 0, len)` без повторного поиска.
4. `registerAsParallelCapable()` и параллельный define независимых классов.
5. `Class.forName(name, false, loader)` в обоих режимах, чтобы инициализация не портила сравнение.
6. Версионный loader на каждую новую версию модуля: старый закрывается, новый использует готовый индекс.

### 3.5 Почему так не делает стандартный загрузчик

- **Безопасность:** parent-first мешает подменить `java.lang.String` своим классом; загрузчик консультирует security policy и назначает права.
- **Идентичность класса:** JVMS §5.3 — класс определяется парой (имя, defining loader). Смена делегирования меняет `==` между `Class<?>`, ломает `ServiceLoader`, `ResourceBundle`, `instanceof` между загрузчиками.
- **Универсальность:** `URLClassLoader` работает с любыми URL и динамически меняющимся classpath (`addURL`); индекс предполагает фиксированную структуру.
- **Цена индекса:** в OpenJDK предлагали глобальный кэш resource→jar, но отметили рост стартапа и памяти; платформа намеренно ленива. `JarIndex` (`INDEX.LIST`) был **удалён в JDK 22** (JDK-8302819) из-за multi-release jar и сложности поддержки.
- **Метаданные:** подписи, sealed-пакеты, multi-release требуют учёта в индексе.
- **Инструменты:** агенты, JFR, hot-swap и unload ожидают стандартную модель; кастомная иерархия требует явного снятия ссылок.

### 3.6 Интеграция в IDEA как следующая итерация

Добавляются Gradle + `gradle-intellij-plugin`, `plugin.xml`, `AnAction`, `DialogWrapper`, запуск через `runIde` в sandbox. Вызывается тот же `BenchmarkRunner`; ядро не меняется.

---

## 4. Структура проекта

```text
E:\kursach\
  PLAN.md
  README.md
  src\
    loader\
      ModuleLoader.java
      StandardModuleLoader.java
      FastModuleLoader.java
      JarIndex.java
      ClassScanner.java
      LoadMetrics.java
      LoadResult.java
    bench\
      ModuleGenerator.java
      Worker.java
      BenchmarkRunner.java
      Csv.java
    ui\
      MainFrame.java
      MetricsTableModel.java
  results\
    metrics.csv
    screenshots\
  doc\
    report.md
```

Пакеты не зависят циклически: `loader` и `bench` не знают про `ui`.

---

## 5. Спецификация классов и сигнатур

### 5.1 `loader.ModuleLoader`

```java
public interface ModuleLoader extends AutoCloseable {
    String name();                     // "standard" | "fast"
    LoadResult load(Path jar,
                    List<String> classNames,
                    boolean initialize) throws Exception;
}
```

Оба загрузчика получают **один и тот же** список имён классов, полученный `ClassScanner` из jar. Это обеспечивает справедливость сравнения.

### 5.2 `loader.LoadMetrics`

Плоский класс (без `record`, чтобы не зависеть от версии JDK):

```java
public final class LoadMetrics {
    public long totalNanos, indexNanos, readNanos, defineNanos,
                resolveNanos, initNanos, allocatedBytes;
    public int classesLoaded, bytesRead, cacheHits, cacheMisses, delegatedLookups;
}
```

### 5.3 `loader.LoadResult`

```java
public final class LoadResult {
    public final Class<?>[] classes;   // blackhole для JIT
    public final LoadMetrics metrics;
}
```

### 5.4 `loader.ClassScanner`

```java
public final class ClassScanner {
    public static List<String> classNames(Path jar) throws IOException;
    public static long totalClassBytes(Path jar) throws IOException;
}
```

Читает `ZipFile`, отбирает записи, оканчивающиеся на `.class`, игнорирует `module-info.class` и `META-INF/versions/**`. Пре-шаг для обоих режимов, в метрики загрузки не включается (кроме явно измеряемого `T_индекс` быстрого режима).

### 5.5 `loader.JarIndex`

```java
public final class JarIndex implements AutoCloseable {
    public static JarIndex build(Path jar) throws IOException;
    public boolean has(String binaryName);
    public byte[] bytes(String binaryName) throws IOException;  // кэш byte[]
    public ZipFile zip();
}
```

`className → ZipEntry`; `byte[]` кэшируется после первого чтения. Время построения индекса фиксируется отдельно.

### 5.6 `loader.StandardModuleLoader`

```java
public final class StandardModuleLoader implements ModuleLoader {
    // new URLClassLoader(new URL[]{jar.toUri().toURL()}, PlatformLoader.get())
    // Class.forName(name, initialize, loader) для каждого имени
}
```

Родитель: `ClassLoader.getSystemClassLoader().getParent()` (расширенный загрузчик). Причина — целевой bytecode Java 8, поэтому метод `getPlatformClassLoader()` не используется. JDK 24 компилирует с `--release 8`, благодаря чему код запускается и на JRE 8, и на JBR IDEA, и внутри `app-image`.

### 5.7 `loader.FastModuleLoader`

```java
public final class FastModuleLoader extends ClassLoader implements ModuleLoader {
    static { registerAsParallelCapable(); }

    public FastModuleLoader(ClassLoader parent, JarIndex index, Path jar);

    @Override protected Class<?> loadClass(String name, boolean resolve)
            throws ClassNotFoundException;
    @Override protected Class<?> findClass(String name)
            throws ClassNotFoundException;
}
```

Логика `loadClass`: если имя принадлежит модулю (есть в индексе или начинается с префикса `gen.mod.`) — `findLoadedClass` под `getClassLoadingLock(name)`, затем `findClass`; иначе `parent.loadClass(name)`. Счётчики `delegatedLookups`, `cacheHits`, `cacheMisses` инкрементируются здесь.

`findClass`: `index.bytes(name)` → `defineClass(name, bytes, 0, len)` → при необходимости `definePackage`.

### 5.8 `bench.ModuleGenerator`

```java
public final class ModuleGenerator {
    public static Path generate(Path dir, int count) throws Exception;
}
```

Создаёт `count` классов `gen.mod.GenClass0 … GenClassN-1` с тривиальными методами, компилирует через `javax.tools.ToolProvider.getSystemJavaCompiler()`, упаковывает через `JarOutputStream`. По умолчанию `count = 200`. Результат — `test-module\generated.jar`. Бинарник в репозиторий не кладётся.

### 5.9 `bench.Worker` и `bench.BenchmarkRunner`

`Worker` запускается в отдельном JVM и пишет CSV-строки в переданный файл:

```text
java -cp out bench.Worker <standard|fast> <jar> <runs> <out.csv>
```

Внутри: 3 warm-up прогона, затем `runs` измеряемых; каждый прогон — свежий loader, индекс в быстром режиме переиспользуется; `static volatile Class<?>[] SINK` как blackhole.

`BenchmarkRunner` запускает Worker для обоих режимов, собирает строки, считает медиану и p95, пишет `results\metrics.csv`, возвращает сводку для UI.

### 5.10 `ui.MainFrame`, `ui.MetricsTableModel`

`JFrame` + `JFileChooser` (фильтр `*.jar`) + кнопки «Стандартный», «Наш», «Оба» + `JTable` со строками-метриками и колонками «Стандарт | Наш | Выигрыш». Запуск тяжёлой части — в фоновом потоке (`SwingWorker` либо `new Thread`), кнопка на время блокируется, в статусной строке пишется «Выполняется…».

---

## 6. Протокол эксперимента

| Параметр | Значение |
|---|---|
| Модуль | Один и тот же jar, 200 классов `gen.mod.GenClass*` |
| Режимы | `standard`, `fast` |
| JVM | Отдельный процесс на режим, одинаковые флаги |
| Warm-up | 3 прогона, не попадают в статистику |
| Замеряемых прогонов | 30 |
| Инициализация | `Class.forName(name, false, loader)`, `T_init` — отдельно |
| Статистика | Медиана и p95, не среднее |
| Сценарии | `cold` (первый прогон в свежей JVM), `warm` (последующие) |
| Варианты отчёта | «с учётом построения индекса» и «индекс уже построен» — оба показываются |
| Blackhole | `static volatile Class<?>[] SINK` |

Колонки `results\metrics.csv`:

```text
mode,scenario,run,total_ms,index_ms,read_ms,define_ms,resolve_ms,init_ms,
classes,bytes,cache_hits,cache_misses,delegated,allocated_bytes
```

`ClassLoadingMXBean` — дополнительная колонка с оговоркой: он считает все классы JVM, включая JDK, поэтому шумный. Основная метрика — время и собственные счётчики.

**Ожидаемый честный результат:** 1.2–2× на фазу поиска+definition, 1.05–1.3× на общую подготовку. Если получено 10× — проверить методику (почти наверняка перепутана инициализация или неодинаковый кэш диска).

---

## 7. Ограничения (честно в записке)

- Индекс не учитывает multi-release jar (`META-INF/versions/**`) и подписи jar. Для экспериментов используются обычные jar без этих признаков.
- `findResource`/`ServiceLoader` в быстром загрузчике не реализованы полностью — module-классы без resource-зависимостей.
- Родитель — platform loader, поэтому модуль не видит классов самого приложения. В IDEA-версии родителем стал бы classloader плагина.
- Выигрыш на одном классе ожидается в микросекундах и тонет в шуме; исследование выполняется на пачке из 200 классов.

---

## 8. Расписание на 10 часов

| Этап | Часы | Результат |
|---|---:|---|
| Папка, `README.md`, интерфейс `ModuleLoader`, `LoadMetrics`, `LoadResult` | 1 | Каркас, открывается в IDEA |
| `ClassScanner`, `ModuleGenerator`, `StandardModuleLoader` | 2 | Эталон работает, тестовый jar создаётся |
| `JarIndex`, `FastModuleLoader` (индекс, child-first,parallel capable) | 2.5 | Экспериментальный загрузчик |
| `Worker`, `BenchmarkRunner`, CSV, медиана/p95 | 2 | Воспроизводимые цифры |
| `MainFrame`, `MetricsTableModel`, скриншоты | 1.5 | Интерфейс для защиты |
| Конспект теоретических разделов 3.1–3.7 | 1 | Заготовка пояснительной записки |

**Итого: 10 ч.** Если параллелизм не укладывается — оставляем индекс + child-first, а `registerAsParallelCapable()` выносим в «дальнейшее развитие»; работоспособность от этого не страдает.

---

## 9. Что сдавать

1. Папка `E:\kursach` с исходниками (без бинарников и без Gradle).
2. `README.md` с шагами: открыть папку → Run `bench.BenchmarkMain` → Run `ui.MainFrame`.
3. `results\metrics.csv` и 2 скриншота интерфейса.
4. Пояснительная записка по разделам 3.1–3.7 + раздел «Эксперимент» с таблицей и выводами.
5. Устное демо на 2 минуты: выбрать jar → запустить оба режима → показать колонку «Выигрыш».

---

## 10. Порядок открытия в IDEA (без Gradle)

1. `File → Open → E:\kursach`.
2. Папка `src` распознаётся как Sources Root (при необходимости — правый клик → Mark Directory as → Sources Root).
3. Правый клик по `bench.BenchmarkMain` → `Run 'BenchmarkMain.main()'`.
4. Правый клик по `ui.MainFrame` → `Run 'MainFrame.main()'`.

---

## 11. Риски и меры

| Риск | Мера |
|---|---|
| Выигрыш не воспроизведётся | Сформулировать результат как исследование: найдено узкое место и условия, где выигрыш есть/нет; показать cold и warm |
| Шум замеров | Отдельный JVM, 3 warm-up, 30 прогонов, медиана, blackhole |
| Перегрузка `SystemDictionary` | Свежий процесс на каждый прогон, не тысячи loader'ов в одном JVM |
| Конфликт имён классов | Префикс `gen.mod.` обрабатывается child-first, остальное idёт в parent |
| Утечка классов при перезагрузке | `close()` загрузчика и `JarIndex`, снятие ссылок из UI |
| Препод не разобрался | README с 4 шагами, скриншоты, демо, CSV |

---

## 12. Как именно работает ускорение (пошаговый разбор)

### 12.1 Что делает стандартный `URLClassLoader` для одного класса

Вызов `Class.forName("gen.mod.GenClass137", false, loader)`:

1. JVM смотрит, не был ли уже класс инициатором этого loader'а; если нет — вызывает `loader.loadClass(name, false)`.
2. `findLoadedClass(name)` — поиск в таблице уже загруженных классов.
3. Делегирование вверх: `platform → bootstrap`. Каждый уровень повторяет шаг 2 и ищет в своём источнике. Для нашего класса везде `ClassNotFoundException` — то есть исключения используются как обычный control flow.
4. `URLClassLoader.findClass` → `URLClassPath.getResource("gen/mod/GenClass137.class")`: перебор URL в classpath по очереди. Для jar-элемента при первом обращении создаётся `JarLoader`: открывается файл, читается central directory, строится внутренняя хеш-таблица имён — работа O(число записей).
5. `JarFile.getEntry(...)` — переход в нативный код zip-библиотеки (JNI), хеш-проба по таблице.
6. `getInputStream(entry)` — распаковка (inflate) и копирование байт в `byte[]`.
7. `defineClass(name, bytes, 0, len)` — JVM разбирает classfile, проверяет байт-код, создаёт `Class` в metaspace. Это **неизбежная** часть, одинаковая для всех вариантов.

На следующем классе шаги 2–7 повторяются. При создании нового loader'а для новой версии модуля заново повторяется и шаг 4 (открытие jar + central directory).

### 12.2 Что делает `FastModuleLoader`

**Подготовка — один раз:**

- `JarIndex.build(jar)` открывает `ZipFile`, один раз проходит по всем entry и строит `HashMap<String, ZipEntry>`: бинарное имя класса → положение в архиве. Плюс известные размеры.
- `ZipFile` остаётся открытым между перезагрузками модуля.

**На каждый запрос:**

1. Наш `loadClass(name, false)` смотрит `index.has(name)` — один Java-вызов `HashMap.containsKey`, без JNI и без перебора jar'ов.
2. Если имя наше — сразу `findLoadedClass` под `getClassLoadingLock(name)`, затем `findClass`. Родитель не опрашивается вообще.
3. `findClass`: `index.bytes(name)` — берём entry из карты, при первом чтении распаковываем и кладём `byte[]` в кэш; при последующих перезагрузках берём готовые байты (ни диска, ни inflate).
4. `defineClass(...)` — тот же вызов JVM, что и в эталоне. Ни verification, ни initialization мы не отключаем.
5. Если имени в индексе нет — `parent.loadClass(name)`, как в обычном загрузчике.

**Параллельно:** `registerAsParallelCapable()` и локи по имени класса вместо одного лока на loader → пул потоков может определять независимые классы одновременно. Сильнее всего помогает на холодном чтении, слабее — когда байты уже в кэше и доминирует `defineClass`.

### 12.3 За счёт чего конкретно выигрыш

| Источник | Стандарт | Наш вариант | Экономия |
|---|---|---|---|
| Делегирование | 3–4 вызова `loadClass` + `ClassNotFoundException` на класс | 0 для имён модуля | Полная |
| Поиск в classpath | Перебор всех jar, JNI `getEntry` на каждый | Один `HashMap`-lookup | Почти полная |
| Открытие jar / central directory | Заново на каждый новый loader | Один раз на старте | Полная между.reload'ами |
| Чтение и распаковка | Заново на каждую загрузку | `byte[]` в кэше | Полная между reload'ами |
| `defineClass` + verification | Есть | Есть, одинаково | Нет (честно) |
| Синхронизация | Один лок на loader | Лок по имени класса | При параллельной загрузке |

Одним предложением: **мы заменяем «спросить всех родителей, перебрать все jar, открыть архив и распаковать» на «один хеш-поиск по заранее построенному индексу и готовые байты в памяти», а независимые классы позволяем определять параллельно.**

### 12.4 Цена ускорения

- Индекс надо строить — на **одной** загрузке мы можем быть не быстрее. Выигрыш появляется только при повторных загрузках; поэтому в CSV показываем оба варианта: «с построением индекса» и «индекс уже готов».
- Индекс и `byte[]` живут в heap: это честный обмен памяти на время.
- Child-first для своего префикса — осознанное отклонение от модели parent-first; ограничено префиксом `gen.mod.`, поэтому конфликта имён с JDK на практике нет.
- Индекс не учитывает multi-release и подписанные jar — ограничение зафиксировано в разделе 7.

### 12.5 Аналогии с уже пройденным курсом ОС

- Индекс `имя → entry` — программный аналог **TLB/таблицы страниц**: вместо повторного «обхода» classpath получаем сразу физическое положение байт-кода.
- Кэш `byte[]` — аналог **page cache / demand paging**: первое обращение читает с диска, последующие — из памяти.
- Child-first и порядок поиска — аналог **DLL search order**: отсюда же растёт и защита parent-first от подмены системных классов.
- Локи по имени класса — **мелкозернистая синхронизация** вместо одного большого мьютекса (темы «гонки», «семфоры/мьютексы»).

Доступ к файлам книг не нужен: достаточно уже пройденных тем 3–4, 12–18, 21–22, 28–29.

---

## 13. Упаковка в отдельный exe — стоит ли

**Стоит, но в самом конце и как опцию**, после того как работают ядро, метрики и интерфейс. Это чисто упаковка готового кода, на исследование она не влияет.

1. **Минимум:** `jar cfe build\app.jar ui.MainFrame -C out .` → запуск `java -jar app.jar`. Переносимо, но не `.exe`.
2. **Рекомендуемый вариант (включён в объём генерации):**  
   `"C:\Program Files\Java\jdk-24\bin\jpackage.exe" --type app-image --input build --main-jar app.jar --name FastLoaderDemo --dest dist` → получается папка `dist\FastLoaderDemo\` с `FastLoaderDemo.exe` внутри. Внутри лежит свой JRE — Java ставить не надо. Для `app-image` WiX не требуется. Стоимость ~20–40 минут.
3. **Не стоит:** GraalVM `native-image`. Он плохо дружит с динамической загрузкой классов — ровно с тем, что мы исследуем; велик риск ошибок с `ClassLoader` и reflection.

Порядок приоритетов: ядро и честные замеры → интерфейс → `app-image` как финальный шаг генерации.

---

## 14. Исполняемый план генерации (сам инструктаж)

Данный раздел — рабочий runbook для того, кто пишет код. Порядок шагов фиксирован, каждый шаг имеет контрольную точку. Разделы про подготовку к защите и пояснительную записку **в эту генерацию не входят** по явной просьбе пользователя.

### 14.0 Окружение (проверено)

| Что | Значение |
|---|---|
| Проект | `E:\kursach` (не git-репозиторий) |
| JDK для сборки | `C:\Program Files\Java\jdk-24\bin\javac.exe`, `jar.exe`, `jpackage.exe` |
| JRE в PATH | `java version "1.8.0_401"` → `C:\Program Files (x86)\Common Files\Oracle\Java\javapath\java.exe` |
| IDEA | `C:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.1.3` (JBR со своим `java.exe`) |
| Целевой bytecode | Java 8 (`javac --release 8`), чтобы работало везде: JRE 8, JBR IDEA, jpackage-образ |
| Запрещено | `getPlatformClassLoader()`, `record`, `var`, любые API новее Java 8 в исходниках |

Все команды ниже использовать с полными путями к JDK 24, не полагаясь на `java` из PATH.

### 14.1 Шаг 1 — Каркас и контракты

Создать каталоги `src\loader`, `src\bench`, `src\ui`, `build`, `out`, `results`, `dist`.

Файлы без внешних зависимостей:

- `src/loader/ModuleLoader.java` — интерфейс: `String name()`, `LoadResult load(Path, List<String>, boolean)`, `close()` через `AutoCloseable`.
- `src/loader/LoadMetrics.java` — открытые поля времени/счётчиков из раздела 5.2.
- `src/loader/LoadResult.java` — `Class<?>[] classes` + `LoadMetrics metrics`.

**Контрольная точка:** `javac --release 8 -encoding UTF-8 -d out src\loader\*.java` проходит без ошибок.

### 14.2 Шаг 2 — Сканер и индекс

- `src/loader/ClassScanner.java`: `classNames(Path)` и `totalClassBytes(Path)` через `ZipFile`; отфильтровать `module-info.class` и `META-INF/versions/**`; преобразовать путь записи в бинарное имя.
- `src/loader/JarIndex.java`: `build(Path)` — один проход по entry → `HashMap<String, ZipEntry>`; `has(String)`, `bytes(String)` с кэшем `byte[]`, `close()`.

**Контрольная точка:** отдельный `main` печатает количество найденных классов в сгенерированном jar; ожидаем 200.

### 14.3 Шаг 3 — Эталонный загрузчик

`src/loader/StandardModuleLoader.java`: `new URLClassLoader(new URL[]{jar.toUri().toURL()}, parent)`, где `parent = ClassLoader.getSystemClassLoader().getParent()`. Для каждого имени `Class.forName(name, initialize, loader)`. Замерять время вокруг всего цикла,ClassLoader закрывать в `close()`.

**Контрольная точка:** `SmokeTest` грузит `gen.mod.GenClass0` и `GenClass199`, печатает `getName()` и `getClassLoader()` — оба не `null`.

### 14.4 Шаг 4 — Быстрый загрузчик

`src/loader/FastModuleLoader.java extends ClassLoader implements ModuleLoader`:

- `static { registerAsParallelCapable(); }` — до создания экземпляров.
- Поле `JarIndex`, `Path jar`, префикс `gen.mod.`.
- `loadClass(String, boolean)`: если `index.has(name)` — `findLoadedClass` под `getClassLoadingLock(name)`, затем `findClass`; иначе `parent.loadClass(name)`. Счётчики `delegatedLookups`/`cacheHits`/`cacheMisses`.
- `findClass(String)`: `index.bytes(name)` → `defineClass`; отлов `ClassNotFoundException`.
- `close()`: закрыть `JarIndex`.

**Контрольная точка:** тот же `SmokeTest` с обоими loader'ами; классы получаются разными объектами (`c1 != c2`) — это ожидаемо и объясняется парой (имя, defining loader).

### 14.5 Шаг 5 — Генератор тестового модуля

`src/bench/ModuleGenerator.java`: генерирует 200 исходников `gen.mod.GenClass0…199` с тривиальными методами, компилирует через `ToolProvider.getSystemJavaCompiler()`; если компилятор `null` (запуск под JRE 8) — fallback на `ProcessBuilder` с `C:\Program Files\Java\jdk-24\bin\javac.exe`; упаковывает через `JarOutputStream` в `test-module\generated.jar`.

**Контрольная точка:** jar создаётся, `jar tf generated.jar | findstr GenClass` показывает 200 записей.

### 14.6 Шаг 6 — Бенчмарк

- `src/bench/Worker.java`: аргументы `<standard|fast> <jar> <runs> <out.csv>`; 3 warm-up, затем `runs` замеряемых прогонов; каждый прогон — свежий loader; в быстром режиме индекс переиспользуется; `static volatile Class<?>[] SINK` как blackhole; построчно пишет CSV из раздела 6.
- `src/bench/BenchmarkRunner.java`: `ProcessBuilder` с `java.home + "\bin\java.exe" -cp <java.class.path> bench.Worker ...` для обоих режимов; читает строки, считает медиану и p95, пишет `results\metrics.csv`; возвращает сводку `Map<String, Double>`.
- `src/bench/BenchmarkMain.java`: запускает генератор (если jar отсутствует), затем `BenchmarkRunner`, печатает сводку в консоль.

**Контрольная точка:** `java -cp out bench.BenchmarkMain` создаёт `results\metrics.csv`; проверка адекватности: `fast_total_ms` не меньше 0.5× от `standard_total_ms` и не меньше 0.05× — иначе искать ошибку методики.

### 14.7 Шаг 7 — Интерфейс

- `src/ui/MetricsTableModel.java extends AbstractTableModel`: строки — метрики, колонки — `Стандарт | Наш | Выигрыш`.
- `src/ui/MainFrame.java`: `JFrame`, `JFileChooser` с фильтром `*.jar`, кнопки «Стандартный», «Наш», «Оба», `JTable`, `JLabel` статуса. Тяжёлый запуск — в `new Thread(...)`/`SwingWorker`, кнопки блокируются на время замеров.

**Контрольная точка:** `java -cp out ui.MainFrame` открывает окно; выбор `test-module\generated.jar` → кнопка «Оба» → таблица заполняется; сделать 2 скриншота в `results\screenshots\`.

### 14.8 Шаг 8 — Скрипты и документация запуска

- `build.bat`:(full path) `javac --release 8 -encoding UTF-8 -d out src\loader\*.java src\bench\*.java src\ui\*.java`, затем `jar cfe build\app.jar ui.MainFrame -C out .`.
- `run-benchmark.bat` и `run-ui.bat`: запуск через `C:\Program Files\Java\jdk-24\bin\java.exe -cp out ...`.
- `README.md`: 4 шага — открыть папку в IDEA, Run `bench.BenchmarkMain`, Run `ui.MainFrame`, где лежал результаты. Прямо указать полные пути к JDK 24, чтобы не было зависимости от `java` 8 в PATH.

### 14.9 Шаг 9 — Упаковка в exe

1. Выполнить `build.bat`.
2. `"C:\Program Files\Java\jdk-24\bin\jpackage.exe" --type app-image --input build --main-jar app.jar --name FastLoaderDemo --dest dist`.
3. Проверить запуск `dist\FastLoaderDemo\FastLoaderDemo.exe`: окно открывается, выбор jar работает, таблица заполняется.
4. Если jpackage ругается на отсутствующий WiX — это не наш случай (`app-image`), проверить путь к `jpackage.exe` и наличие `build\app.jar`.

### 14.10 Шаг 10 — Финальная самопроверка

- Удалить временные папки `gen_src` и случайные csv-файлы в корне, оставить `results\metrics.csv`.
- Проверить, что из `README.md` всё запускается с чистого состояния (удалить `out`, `build`, `dist`, `test-module` и выполнить шаги 8–9 заново).
- Состав сдачи: `src\`, `README.md`, `PLAN.md`, `results\metrics.csv`, `results\screenshots\`, `dist\FastLoaderDemo\` (exe), `test-module\generated.jar` (можно пересоздать генератором).

### 14.11 Оценка времени генерации (самопрогноз)

| Шаг | Моё активное время |
|---|---:|
| 14.1 каркас и контракты | 3–5 мин |
| 14.2 сканер и индекс | 5–8 мин |
| 14.3 эталон | 4–6 мин |
| 14.4 быстрый загрузчик | 8–12 мин |
| 14.5 генератор | 5–8 мин |
| 14.6 бенчмарк | 10–15 мин |
| 14.7 интерфейс | 8–12 мин |
| 14.8 скрипты и README | 5–8 мин |
| 14.9 jpackage и проверка exe | 5–10 мин |
| 14.10 чистовая проверка и правки | 5–10 мин |

**Итого чистой генерации: около 60–80 минут активной работы.** С учётом отладки и двух-трёх прогонов бенчмарка реалистично **1–1.5 часа**. Параллельно можно писать только независимые файлы (например, все классы `loader` в одном блоке), но контрольные точки 14.3, 14.4, 14.6 последовательные — их пропускать нельзя.

### 14.12 Что НЕ делаем в этой генерации

- Не пишем пояснительную записку и не готовим ответы на вопросы преподавателя — по отдельной просьбе пользователя.
- Не делаем IDEA-плагин, Gradle, `plugin.xml`, `AnAction`, `DialogWrapper`, sandbox.
- Не делаем GraalVM `native-image`.
- Не добавляем новые зависимости и не меняем целевую версию bytecode.


