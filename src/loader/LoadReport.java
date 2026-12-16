package loader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Детальный отчёт о загрузке: классы, источники и события. */
public final class LoadReport {
    public final String mode;
    public final List<ClassRecord> classes;
    public final List<String> events;
    public final String indexSource;

    public LoadReport(String mode, String indexSource) {
        this.mode = mode;
        this.indexSource = indexSource;
        this.classes = new ArrayList<ClassRecord>();
        this.events = new ArrayList<String>();
    }

    public void addClass(ClassRecord record) {
        classes.add(record);
    }

    public void addEvent(String event) {
        events.add(event);
    }

    public List<ClassRecord> sortedClasses() {
        List<ClassRecord> copy = new ArrayList<ClassRecord>(classes);
        Collections.sort(copy, (a, b) -> a.name.compareTo(b.name));
        return copy;
    }
}
