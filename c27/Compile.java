import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

public class Compile {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args.length > 0 ? args[0] : ".").toAbsolutePath();
        Path output = Paths.get(args.length > 1
                ? args[1]
                : root.resolve("target/c27-classes").toString()).toAbsolutePath();
        Path csv = Paths.get(args.length > 2
                ? args[2]
                : output.resolve("java_alert_cases.csv").toString()).toAbsolutePath();
        Files.createDirectories(output);
        Files.createDirectories(csv.getParent());

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("A JDK with the Java compiler is required");
        }

        List<Path> sources = List.of(
                root.resolve("backend/src/main/java/com/smartstock/billing/InvoiceCalculator.java"),
                root.resolve("backend/src/main/java/com/smartstock/dashboard/DashboardDtos.java"),
                root.resolve("backend/src/main/java/com/smartstock/dashboard/StockAlertClassifier.java"),
                root.resolve("backend/src/main/java/com/smartstock/finance/ProfitCalculator.java"),
                root.resolve("c27/ShopIntegrationTest.java"));
        for (Path source : sources) {
            if (!Files.isRegularFile(source)) {
                throw new IllegalArgumentException("Required source file not found: " + source);
            }
        }

        List<String> compilerArgs = new java.util.ArrayList<>(
                List.of("-d", output.toString(), "-Xlint:all"));
        sources.forEach(source -> compilerArgs.add(source.toString()));
        int result = compiler.run(null, null, null, compilerArgs.toArray(new String[0]));
        System.out.println("javac exit " + result + " (" + sources.size() + " files)");
        if (result != 0) {
            System.exit(result);
        }

        Process process = new ProcessBuilder(
                Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", output.toString(), "ShopIntegrationTest", csv.toString())
                .inheritIO()
                .start();
        System.exit(process.waitFor());
    }
}
