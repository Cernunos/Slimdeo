// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.architecture;

import com.sun.source.tree.CaseTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

/** Source metrics from the same Java grammar as the project's compiler. */
final class JavaSourceMetrics {
    enum Metric {
        COMPLEXITY(12), METHOD_LINES(60), TYPE_LINES(400), TYPE_METHODS(35);

        final int threshold;

        Metric(int threshold) {
            this.threshold = threshold;
        }
    }

    record Key(Metric metric, String symbol) {
    }

    record Measurement(Key key, int value, Path source, long line) {
        String reportLine() {
            return key.metric() + "\t" + value + "\t" + key.symbol() + "\t"
                    + source.toString().replace('\\', '/') + ":" + line;
        }
    }

    private JavaSourceMetrics() {
    }

    static List<Measurement> read(Path sourceRoot) throws IOException {
        Path root = sourceRoot.toAbsolutePath().normalize();
        List<Path> sources;
        try (var tree = Files.walk(root)) {
            sources = tree.filter(path -> path.toString().endsWith(".java"))
                    .filter(Files::isRegularFile).sorted().toList();
        }
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("No Java sources under " + sourceRoot);
        }
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var result = new ArrayList<Measurement>();
        try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null, files, diagnostics, List.of("--release", "25", "-proc:none"),
                    null, files.getJavaFileObjectsFromPaths(sources));
            var positions = Trees.instance(task).getSourcePositions();
            for (var unit : task.parse()) {
                var source = root.relativize(Path.of(unit.getSourceFile().toUri()));
                new Declarations(unit, source, positions, result).scan(unit, null);
            }
        }
        var errors = diagnostics.getDiagnostics().stream().filter(item -> item.getKind() == Diagnostic.Kind.ERROR)
                .toList();
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("Cannot measure Java sources with syntax errors: " + errors);
        }
        result.sort(Comparator.comparing((Measurement item) -> item.key().metric())
                .thenComparing(item -> item.key().symbol()));
        return List.copyOf(result);
    }

    private static final class Declarations extends TreePathScanner<Void, Void> {
        private final CompilationUnitTree unit;
        private final Path source;
        private final SourcePositions positions;
        private final List<Measurement> result;
        private final ArrayDeque<Type> owners = new ArrayDeque<>();

        private Declarations(CompilationUnitTree unit, Path source, SourcePositions positions, List<Measurement> result) {
            this.unit = unit;
            this.source = source;
            this.positions = positions;
            this.result = result;
        }

        @Override
        public Void visitClass(ClassTree tree, Void unused) {
            Type enclosing = owners.peek();
            String name = tree.getSimpleName().toString();
            String symbol;
            if (enclosing == null) {
                symbol = unit.getPackageName() == null ? name : unit.getPackageName() + "." + name;
            } else if (getCurrentPath().getParentPath().getLeaf() instanceof ClassTree) {
                symbol = enclosing.symbol + "$" + name;
            } else {
                symbol = enclosing.symbol + "$" + ++enclosing.localTypes + name;
            }
            add(Metric.TYPE_LINES, symbol, lines(tree), tree);
            var methods = tree.getMembers().stream().filter(MethodTree.class::isInstance).count();
            add(Metric.TYPE_METHODS, symbol, Math.toIntExact(methods), tree);
            owners.push(new Type(symbol));
            super.visitClass(tree, unused);
            owners.pop();
            return null;
        }

        @Override
        public Void visitMethod(MethodTree tree, Void unused) {
            if (tree.getBody() != null) {
                String parameters = tree.getParameters().stream()
                        .map(parameter -> parameter.getType().toString().replaceAll("\\s+", ""))
                        .collect(Collectors.joining(","));
                String symbol = owners.getFirst().symbol + "#" + tree.getName() + "(" + parameters + ")";
                var complexity = new Complexity();
                complexity.scan(tree.getBody(), null);
                add(Metric.COMPLEXITY, symbol, complexity.value, tree);
                add(Metric.METHOD_LINES, symbol, lines(tree), tree);
            }
            return super.visitMethod(tree, unused);
        }

        private void add(Metric metric, String symbol, int value, Tree tree) {
            result.add(new Measurement(new Key(metric, symbol), value, source, line(positions.getStartPosition(unit, tree))));
        }

        private int lines(Tree tree) {
            return Math.toIntExact(line(positions.getEndPosition(unit, tree) - 1)
                    - line(positions.getStartPosition(unit, tree)) + 1);
        }

        private long line(long position) {
            if (position < 0) {
                throw new IllegalArgumentException("Missing source position in " + source);
            }
            return unit.getLineMap().getLineNumber(position);
        }

        private static final class Type {
            private final String symbol;
            private int localTypes;

            private Type(String symbol) {
                this.symbol = symbol;
            }
        }
    }

    private static final class Complexity extends TreeScanner<Void, Void> {
        private int value = 1;

        @Override
        public Void scan(Tree tree, Void unused) {
            if (tree == null || tree instanceof ClassTree) {
                return null;
            }
            switch (tree.getKind()) {
                case IF, FOR_LOOP, ENHANCED_FOR_LOOP, WHILE_LOOP, DO_WHILE_LOOP, CATCH,
                     CONDITIONAL_EXPRESSION, CONDITIONAL_AND, CONDITIONAL_OR -> value++;
                case CASE -> {
                    var branch = (CaseTree) tree;
                    if (branch.getLabels().stream().anyMatch(label -> label.getKind() != Tree.Kind.DEFAULT_CASE_LABEL)) {
                        value++;
                    }
                    if (branch.getGuard() != null) {
                        value++;
                    }
                }
                default -> { }
            }
            return super.scan(tree, unused);
        }
    }
}
