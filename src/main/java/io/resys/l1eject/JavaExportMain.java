package io.resys.l1eject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import io.resys.limaone.model.DecisionTable;
import io.resys.limaone.model.DecisionTable.DecisionStatement;
import io.resys.limaone.model.Flow;
import io.resys.limaone.model.FlowTask;
import io.resys.limaone.model.ImmutableDecisionTable;
import io.resys.limaone.model.ImmutableFlow;
import io.resys.limaone.model.ImmutableFlowTask;
import io.resys.limaone.model.ImmutableModel;
import io.resys.limaone.model.ImmutableModelWorld;
import io.resys.limaone.model.Model.BodyType;
import io.resys.limaone.program.Compiler.Bundle;
import io.resys.limaone.spi.ast.AST_ParserImpl;
import io.resys.limaone.spi.ast.CST_YamlParser;
import io.resys.limaone.spi.ast.decisiontable.DecisionCSTToCommands;
import io.resys.limaone.spi.ast.decisiontable.MutableYamlDecision;
import io.resys.limaone.spi.compiler.CompilerImpl;
import io.resys.limaone.spi.runtime.DefaultEnvironmentProperties;
import io.resys.limaone.spi.runtime.DefaultEnvironmentProperties.ModelDbConfig;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;

/**
 * Converts a folder of limaone assets to Java: compiles them in memory as one world, generates the Java with
 * JavaExport, writes it under `<out>/src` and compiles it into `<out>/classes` as a check.
 * Arguments: `<assetFolder> [outFolder=target/java-export-out] [package=generated.assets]`.
 * Asset files, recursively: *.txt / *.java flow tasks, *.json decision tables (command arrays), *.yaml / *.yml flows,
 * or decision tables when the file has a `hitPolicy:` or `table:` line. Other files are skipped.
 * Exits with 1 when the generated Java doesn't compile.
 */
public class JavaExportMain {
  private static final CompilerImpl COMPILER = new CompilerImpl(DefaultEnvironmentProperties.builder()
      .dbConfig(ModelDbConfig.external(() -> { throw new IllegalStateException("no database: assets are compiled in memory"); }))
      .defaultTenantName("in-memory")
      .build());

  public static void main(String[] args) throws Exception {
    if(args.length < 1) {
      System.err.println("usage: JavaExportMain <assetFolder> [outFolder] [package]");
      System.exit(2);
    }
    final var in = Path.of(args[0]);
    final var out = Path.of(args.length > 1 ? args[1] : "target/java-export-out");
    final var packageName = args.length > 2 ? args[2] : "generated.assets";

    final var world = ImmutableModelWorld.builder().name("l1-eject");
    var flows = 0;
    var others = 0;
    try(final var paths = Files.walk(in)) {
      for(final var path : paths.filter(Files::isRegularFile).sorted().toList()) {
        final var name = path.getFileName().toString().toLowerCase();
        final var content = Files.readString(path, StandardCharsets.UTF_8);
        if(name.endsWith(".txt") || name.endsWith(".java")) {
          visitFlowTask(world, path.toString(), content);
          others++;
        } else if(name.endsWith(".json")) {
          visitDecisionTable(world, path.toString(), content);
          others++;
        } else if(name.endsWith(".yaml") || name.endsWith(".yml")) {
          final var isDecision = content.lines().anyMatch(line -> line.startsWith("hitPolicy:") || line.startsWith("table:"));
          if(isDecision) {
            visitDecisionTable(world, path.toString(), visitDecisionYaml(path, content));
            others++;
          } else {
            visitFlow(world, path.toString(), content);
            flows++;
          }
        } else {
          System.out.println("skipped, unknown file type: " + path);
        }
      }
    }
    System.out.println("read " + flows + " flows and " + others + " decision tables / flow tasks from " + in.toAbsolutePath());

    final Bundle bundle = COMPILER.compile(world.build()).id("l1-eject").cacheKey(LocalDateTime.now().toString()).build().getBundle();
    final var export = JavaExport.of(packageName);
    bundle.queryFlows().forEach(program -> {
      program.getErrors().forEach(e -> System.out.println("WARN flow '" + program.getName() + "' compile error: " + e.getMsg()));
      export.flow(program);
    });
    bundle.queryDecisions().forEach(program -> {
      program.getErrors().forEach(e -> System.out.println("WARN decision table '" + program.getName() + "' compile error: " + e.getMsg()));
      export.decision(program);
    });
    bundle.queryFlowTasks().forEach(program -> {
      program.getErrors().forEach(e -> System.out.println("WARN flow task '" + program.getName() + "' compile error: " + e.getMsg()));
      export.flowTask(program);
    });
    final var result = export.build();
    result.warnings().forEach(w -> System.out.println("WARN not translated: " + w));

    final var src = out.resolve("src");
    final var classes = out.resolve("classes");
    // Files of an earlier run would compile together with this one: the package folders are emptied first.
    for(final var dir : List.of(src.resolve(packageName.replace('.', '/')), classes.resolve(packageName.replace('.', '/')))) {
      if(Files.exists(dir)) {
        try(final var paths = Files.walk(dir)) {
          for(final var path : paths.sorted(Comparator.reverseOrder()).toList()) {
            Files.delete(path);
          }
        }
      }
    }
    final var errors = JavaExport.writeAndCompile(result.files(), src, classes);
    System.out.println("wrote " + result.files().size() + " files to " + src.toAbsolutePath());
    if(!errors.isEmpty()) {
      System.err.println("generated code doesn't compile:");
      errors.forEach(System.err::println);
      System.exit(1);
    }
  }

  private static void visitFlow(ImmutableModelWorld.Builder world, String id, String content) {
    final var ast = COMPILER.getParser().parseFlow().syntax(content).parse();
    world.putFlows(id, ImmutableModel.<Flow>builder()
        .id(id)
        .bodyHash(ast.getHash())
        .bodyType(BodyType.FLOW)
        .body(ImmutableFlow.builder().flowName(ast.getName()).flowValue(content).build())
        .build());
  }

  private static void visitFlowTask(ImmutableModelWorld.Builder world, String id, String content) {
    final var ast = COMPILER.getParser().parseFlowTask().syntax(content).parse();
    world.putFlowTasks(id, ImmutableModel.<FlowTask>builder()
        .id(id)
        .bodyHash(ast.getHash())
        .bodyType(BodyType.FLOW_TASK)
        .body(ImmutableFlowTask.builder().taskName(ast.getName()).taskValue(content).build())
        .build());
  }

  // A decision table as the JSON array of commands the composer stores.
  private static void visitDecisionTable(ImmutableModelWorld.Builder world, String id, String content) {
    final List<DecisionStatement> nodes = new ArrayList<>();
    new JsonArray(content).forEach(e -> nodes.add(((JsonObject) e).mapTo(DecisionStatement.class)));
    final var ast = COMPILER.getParser().parseDecisionTable().nodes(nodes).parse();
    world.putDecisionTables(id, ImmutableModel.<DecisionTable>builder()
        .id(id)
        .bodyHash(ast.getHash())
        .bodyType(BodyType.DECISION_TABLE)
        .body(ImmutableDecisionTable.builder().name(ast.getName()).nodes(nodes).build())
        .build());
  }

  // A decision table in the YAML table syntax, turned into the composer's commands.
  private static String visitDecisionYaml(Path path, String yaml) {
    final var parser = new CST_YamlParser<MutableYamlDecision>(AST_ParserImpl.builder().props(), new MutableYamlDecision());
    final var result = parser.parseCST(yaml);
    if(!result.getItem2().isEmpty()) {
      throw new IllegalArgumentException("Decision table " + path + " has parse errors: " + result.getItem2());
    }
    return new JsonArray(new DecisionCSTToCommands().convert(result.getItem1())).encode();
  }
}
