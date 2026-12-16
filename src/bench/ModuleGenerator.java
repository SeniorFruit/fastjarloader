package bench;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

/** Создаёт тестовый jar с 200 простыми классами. Это тестовые данные, а не ограничение входа. */
public final class ModuleGenerator {
    private static final String JAVAC = "C:\\Program Files\\Java\\jdk-24\\bin\\javac.exe";
    private static final String PACKAGE = "gen.mod";
    private static final String CLASS_PREFIX = "GenClass";

    private ModuleGenerator() {
    }

    public static void main(String[] args) throws Exception {
        int count = args.length > 0 ? Integer.parseInt(args[0]) : 200;
        Path dir = Paths.get(args.length > 1 ? args[1] : "test-module");
        Path jar = generate(dir, count);
        System.out.println("GENERATED=" + jar.toAbsolutePath() + " classes=" + count);
    }

    public static Path generate(Path dir, int count) throws Exception {
        Path sourceDir = dir.resolve("gen_src");
        Path classesDir = dir.resolve("gen_classes");
        Path jar = dir.resolve("generated.jar");
        Path packageDir = sourceDir.resolve(PACKAGE.replace('.', File.separatorChar));

        Files.createDirectories(packageDir);
        Files.createDirectories(classesDir);

        List<String> sourceFiles = new ArrayList<String>();
        for (int i = 0; i < count; i++) {
            String simpleName = CLASS_PREFIX + i;
            String source = "package " + PACKAGE + ";\n"
                    + "public class " + simpleName + " {\n"
                    + "  public int value() { return " + i + "; }\n"
                    + "  public String label() { return \"" + simpleName + "\"; }\n"
                    + "}\n";
            Path file = packageDir.resolve(simpleName + ".java");
            Files.write(file, source.getBytes("UTF-8"));
            sourceFiles.add(file.toString());
        }

        List<String> compilerArgs = new ArrayList<String>();
        compilerArgs.add("-encoding");
        compilerArgs.add("UTF-8");
        compilerArgs.add("-d");
        compilerArgs.add(classesDir.toString());
        compilerArgs.addAll(sourceFiles);

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        int result;
        if (compiler != null) {
            result = compiler.run(null, null, null, compilerArgs.toArray(new String[0]));
        } else {
            List<String> fullCommand = new ArrayList<String>();
            fullCommand.add(JAVAC);
            fullCommand.addAll(compilerArgs);
            ProcessBuilder builder = new ProcessBuilder(fullCommand);
            builder.inheritIO();
            result = builder.start().waitFor();
        }
        if (result != 0) {
            throw new IOException("javac failed with code " + result);
        }

        List<Path> classFiles = new ArrayList<Path>();
        try (Stream<Path> walk = Files.walk(classesDir)) {
            walk.filter(path -> path.toString().endsWith(".class")).forEach(classFiles::add);
        }
        Collections.sort(classFiles);

        try (JarOutputStream output = new JarOutputStream(new FileOutputStream(jar.toFile()))) {
            for (Path classFile : classFiles) {
                String entryName = classesDir.relativize(classFile).toString()
                        .replace(File.separatorChar, '/');
                output.putNextEntry(new JarEntry(entryName));
                Files.copy(classFile, output);
                output.closeEntry();
            }
        }
        return jar;
    }
}
