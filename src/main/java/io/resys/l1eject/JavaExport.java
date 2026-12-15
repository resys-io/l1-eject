package io.resys.l1eject;

/*-
 * #%L
 * limaone-compiler
 * %%
 * Copyright (C) 2015 - 2026 Copyright 2022 ReSys OÜ
 * %%
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * #L%
 */

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

import javax.lang.model.element.Modifier;

import org.codehaus.groovy.ast.ClassCodeVisitorSupport;
import org.codehaus.groovy.ast.expr.BinaryExpression;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.Phases;
import org.codehaus.groovy.control.SourceUnit;
import org.springframework.expression.spel.SpelNode;
import org.springframework.expression.spel.ast.BooleanLiteral;
import org.springframework.expression.spel.ast.CompoundExpression;
import org.springframework.expression.spel.ast.FloatLiteral;
import org.springframework.expression.spel.ast.IntLiteral;
import org.springframework.expression.spel.ast.LongLiteral;
import org.springframework.expression.spel.ast.NullLiteral;
import org.springframework.expression.spel.ast.OpAnd;
import org.springframework.expression.spel.ast.OpEQ;
import org.springframework.expression.spel.ast.OpGE;
import org.springframework.expression.spel.ast.OpGT;
import org.springframework.expression.spel.ast.OpLE;
import org.springframework.expression.spel.ast.OpLT;
import org.springframework.expression.spel.ast.OpNE;
import org.springframework.expression.spel.ast.OpOr;
import org.springframework.expression.spel.ast.OperatorNot;
import org.springframework.expression.spel.ast.PropertyOrFieldReference;
import org.springframework.expression.spel.ast.RealLiteral;
import org.springframework.expression.spel.ast.StringLiteral;
import org.springframework.expression.spel.standard.SpelExpression;
import org.springframework.expression.spel.standard.SpelExpressionParser;

import com.squareup.javapoet.AnnotationSpec;
import com.squareup.javapoet.ClassName;
import com.squareup.javapoet.CodeBlock;
import com.squareup.javapoet.FieldSpec;
import com.squareup.javapoet.JavaFile;
import com.squareup.javapoet.MethodSpec;
import com.squareup.javapoet.ParameterSpec;
import com.squareup.javapoet.ParameterizedTypeName;
import com.squareup.javapoet.TypeName;
import com.squareup.javapoet.TypeSpec;

import io.resys.limaone.ast.Flow_AST.CaseStatement;
import io.resys.limaone.ast.Flow_AST.DecisionTableStatement;
import io.resys.limaone.ast.Flow_AST.FlowTaskStatement;
import io.resys.limaone.ast.Flow_AST.InputsStatement;
import io.resys.limaone.ast.Flow_AST.ManyTasksStatement;
import io.resys.limaone.ast.Flow_AST.MappingStatement;
import io.resys.limaone.ast.Flow_AST.NextStatement;
import io.resys.limaone.ast.Flow_AST.OneTaskStatement;
import io.resys.limaone.ast.Flow_AST.PointerStatement;
import io.resys.limaone.ast.Flow_AST.ReturnsStatement;
import io.resys.limaone.ast.Flow_AST.StatementType;
import io.resys.limaone.ast.Flow_AST.SwitchStatement;
import io.resys.limaone.model.DecisionTable.HitPolicy;
import io.resys.limaone.model.FlowTask.FlowTaskPropType;
import io.resys.limaone.model.Parameter;
import io.resys.limaone.model.Parameter.ValueType;
import io.resys.limaone.program.DecisionProgram;
import io.resys.limaone.program.DecisionProgram.DecisionRow;
import io.resys.limaone.program.DecisionProgram.DecisionRowAccepts;
import io.resys.limaone.program.FlowProgram;
import io.resys.limaone.program.FlowTaskProgram;
import io.resys.limaone.program.Program.ProgramStatus;
import io.resys.limaone.spi.groovy.JavaClassMeta;
import io.resys.limaone.spi.program.expression.OperationNumber;
import io.resys.l1eject.support.Dt;
import io.resys.l1eject.support.Flows;
import io.resys.l1eject.support.Runtime;
import io.resys.l1eject.support.ServiceData;
import io.vertx.core.json.JsonArray;
import lombok.Builder;
import lombok.Value;

/**
 * Turns compiled decision tables, flow tasks and flows into plain Java that needs only the JDK and Lombok.
 * A decision table becomes a class with `Input` / `Output` POJOs, its rows as conditions written out in Java and one
 * `execute`. A flow becomes a class with `Input` / `Output` POJOs and one `execute` that calls one method per step in
 * flow order, switches as if / else. A flow task's Java source is copied with `==` / `!=` rewritten to Objects.equals.
 * Returns the sources by relative path, plus one warning per construct that couldn't be translated.
 * WARNING: the support classes' sources are read from the classpath (the pom copies them in as resources).
 */
public class JavaExport {
  private static final List<Class<?>> SUPPORT_CLASSES = List.of(Dt.class, Flows.class, Runtime.class, ServiceData.class);
  // Flow tasks are compiled by the engine with these visible without imports.
  private static final List<String> FLOW_TASK_STAR_IMPORTS = List.of(
      List.class.getPackageName(), Serializable.class.getPackageName(), URL.class.getPackageName());
  private static final List<Class<?>> FLOW_TASK_IMPORTS = List.of(
      BigDecimal.class, BigInteger.class, LocalDate.class, Period.class, DateTimeFormatter.class, DayOfWeek.class, Duration.class);
  private static final int ROWS_PER_METHOD = 200;
  private static final Set<String> KEYWORDS = Set.of(
      "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue", "default",
      "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "goto", "if", "implements", "import",
      "instanceof", "int", "interface", "long", "native", "new", "package", "private", "protected", "public", "return",
      "short", "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try",
      "void", "volatile", "while", "true", "false", "null", "var", "record", "yield");
  // Field names that would clash with Lombok's builder or Object's methods.
  private static final Set<String> RESERVED_FIELDS = Set.of("builder", "build", "toBuilder", "hashCode", "equals", "toString", "getClass");
  private static final TypeName OBJECT = TypeName.get(Object.class);
  private static final TypeName MAP_OF_OBJECTS = ParameterizedTypeName.get(Map.class, String.class, Object.class);

  /** Generated sources by path relative to a source root (`a/b/Name.java`), and what couldn't be translated. */
  public record Result(Map<String, String> files, List<String> warnings) {}

  private record Field(String name, String javaName, TypeName type) {
    private String getter() {
      return "get" + Character.toUpperCase(javaName.charAt(0)) + javaName.substring(1);
    }
  }

  private record Val(CodeBlock code, TypeName type) {
    private static final Val NULL = new Val(CodeBlock.of("null"), OBJECT);
  }

  // One readable member of a POJO: a Lombok getter (DT and flow POJOs) or a plain field (copied flow-task beans).
  private record Member(String name, String javaName, TypeName type, boolean isGetter) {
    private CodeBlock read(CodeBlock owner) {
      return isGetter ?
          CodeBlock.of("$L.get$L()", owner, Character.toUpperCase(javaName.charAt(0)) + javaName.substring(1)) :
          CodeBlock.of("$L.$N", owner, javaName);
    }
  }

  private final String packageName;
  private final Map<String, DecisionProgram> decisions = new LinkedHashMap<>();
  private final Map<String, FlowTaskProgram> flowTasks = new LinkedHashMap<>();
  private final Map<String, FlowProgram> flows = new LinkedHashMap<>();
  private final Map<String, String> files = new LinkedHashMap<>();
  private final List<String> warnings = new ArrayList<>();
  private final Set<String> usedClassNames = new HashSet<>();
  private final Map<String, DecisionVisitor> decisionModels = new LinkedHashMap<>();
  private final Map<String, ClassName> flowTaskClasses = new LinkedHashMap<>();
  private final ClassName dt;
  private final ClassName flowsHelper;
  private final ClassName runtime;
  // Readable members of every POJO type the generated code knows: DT inputs / outputs, flow-task beans.
  private final Map<TypeName, List<Member>> pojos = new HashMap<>();
  private final ClassName services;

  private JavaExport(String packageName) {
    this.packageName = packageName;
    this.dt = ClassName.get(packageName, Dt.class.getSimpleName());
    this.flowsHelper = ClassName.get(packageName, Flows.class.getSimpleName());
    this.runtime = ClassName.get(packageName, Runtime.class.getSimpleName());
    this.services = ClassName.get(packageName, "Services");
  }

  /** New export writing every class into one package. */
  public static JavaExport of(String packageName) {
    return new JavaExport(packageName);
  }

  /** Adds a decision table; a second table with the same name replaces the first. */
  public JavaExport decision(DecisionProgram program) {
    decisions.put(program.getName(), program);
    return this;
  }

  /** Adds a flow task; a second task with the same name replaces the first. */
  public JavaExport flowTask(FlowTaskProgram program) {
    flowTasks.put(program.getName(), program);
    return this;
  }

  /** Adds a flow; the decision tables and flow tasks it calls must be added too, or their steps throw when run. */
  public JavaExport flow(FlowProgram program) {
    flows.put(program.getName(), program);
    return this;
  }

  /** Generates every source: support classes, one class per decision table, flow task and flow, and `Services`. */
  public Result build() {
    SUPPORT_CLASSES.forEach(type -> usedClassNames.add(type.getSimpleName()));
    usedClassNames.add(services.simpleName());
    visitSupport();
    for(final var ft : flowTasks.values()) {
      if(ft.getStatus() != ProgramStatus.UP) {
        warnings.add("flow task '" + ft.getName() + "': status " + ft.getStatus() + ", not generated; flow steps calling it throw");
        continue;
      }
      final var simpleName = JavaClassMeta.parse(ft.getAst().getValue()).getClassName();
      usedClassNames.add(simpleName);
      flowTaskClasses.put(ft.getName(), ClassName.get(packageName, simpleName));
    }
    for(final var program : decisions.values()) {
      final var model = new DecisionVisitor(program, ClassName.get(packageName, unique(typeName(program.getName()) + "Dt", usedClassNames)));
      decisionModels.put(program.getName(), model);
      write(model.className, model.visitDecisionTable());
    }
    for(final var ft : flowTasks.values()) {
      if(flowTaskClasses.containsKey(ft.getName())) {
        files.put(path(flowTaskClasses.get(ft.getName()).simpleName()), visitFlowTask(ft));
      }
    }
    write(services, visitServices());
    for(final var program : flows.values()) {
      final var className = ClassName.get(packageName, unique(typeName(program.getName()) + "Flow", usedClassNames));
      write(className, new FlowVisitor(program, className).visitFlow());
    }
    return new Result(files, warnings);
  }

  /**
   * Writes the sources under `src` (files with the same path are overwritten) and compiles them with the system javac
   * into `classes` against the running classpath, Lombok included. Returns javac's errors; empty when all compiled.
   */
  public static List<String> writeAndCompile(Map<String, String> sources, Path src, Path classes) throws Exception {
    Files.createDirectories(classes);
    final var paths = new ArrayList<Path>();
    for(final var file : sources.entrySet()) {
      final var path = src.resolve(file.getKey());
      Files.createDirectories(path.getParent());
      Files.writeString(path, file.getValue(), StandardCharsets.UTF_8);
      paths.add(path);
    }
    final var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    final var diagnostics = new javax.tools.DiagnosticCollector<javax.tools.JavaFileObject>();
    try(final var fileManager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
      // Under `mvn exec:java` java.class.path is Maven's own; the generated code needs only Lombok besides the JDK.
      final var lombok = Path.of(Value.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
      final var classpath = lombok + java.io.File.pathSeparator + System.getProperty("java.class.path");
      final var options = List.of("-d", classes.toString(), "-classpath", classpath, "-proc:full", "-nowarn");
      compiler.getTask(null, fileManager, diagnostics, options, null, fileManager.getJavaFileObjectsFromPaths(paths)).call();
    }
    return diagnostics.getDiagnostics().stream()
        .filter(d -> d.getKind() == javax.tools.Diagnostic.Kind.ERROR)
        .map(Object::toString)
        .toList();
  }

  /** Serializable copy of a map for engine inputs. */
  public static Map<String, Serializable> toEngineInput(Map<String, ?> input) {
    final Map<String, Serializable> result = new LinkedHashMap<>();
    input.forEach((k, v) -> result.put(k, (Serializable) v));
    return result;
  }

  /** Java field name of an asset name: camelCase of its letter and digit runs; keywords get a `_` prefix. */
  public static String fieldName(String name) {
    final var type = typeName(name);
    final var result = Character.toLowerCase(type.charAt(0)) + type.substring(1);
    return KEYWORDS.contains(result) ? "_" + result : result;
  }

  /** Java class name of an asset name: PascalCase of its letter and digit runs. */
  public static String typeName(String name) {
    final var result = new StringBuilder();
    for(final var part : name.split("[^A-Za-z0-9]+")) {
      if(!part.isEmpty()) {
        result.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
      }
    }
    if(result.isEmpty() || Character.isDigit(result.charAt(0))) {
      result.insert(0, '_');
    }
    return result.toString();
  }

  private static String constantName(String name) {
    return typeName(name).replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase();
  }

  private static String unique(String name, Set<String> used) {
    var result = name;
    var index = 1;
    while(used.contains(result)) {
      result = name + index++;
    }
    used.add(result);
    return result;
  }

  private String path(String simpleName) {
    return packageName.replace('.', '/') + "/" + simpleName + ".java";
  }

  private void write(ClassName className, TypeSpec type) {
    files.put(path(className.simpleName()), JavaFile.builder(packageName, type).skipJavaLangImports(true).indent("  ").build().toString());
  }

  private void visitSupport() {
    for(final var type : SUPPORT_CLASSES) {
      final var file = type.getName().replace('.', '/') + ".java";
      try(final var in = JavaExport.class.getClassLoader().getResourceAsStream(file)) {
        if(in == null) {
          throw new IllegalStateException("not on the classpath");
        }
        final var src = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        files.put(path(type.getSimpleName()), src.replace("package " + type.getPackageName() + ";", "package " + packageName + ";"));
      } catch(Exception e) {
        throw new IllegalStateException("Can't read support source: " + file + ", " + e.getMessage(), e);
      }
    }
  }

  private TypeSpec visitServices() {
    final var type = TypeSpec.classBuilder(services)
        .addJavadoc("One shared instance per flow task, as the engine keeps one bean per compiled task for every run.\n")
        .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
        .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
    for(final var className : flowTaskClasses.values()) {
      type.addField(FieldSpec.builder(className, constantName(className.simpleName()), Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
          .initializer("new $T()", className).build());
    }
    return type.build();
  }

  // The flow task's source as the engine compiles it: package and class line rebuilt, class annotations dropped.
  private String visitFlowTask(FlowTaskProgram ft) {
    final var meta = JavaClassMeta.parse(ft.getAst().getValue());
    final var src = new StringBuilder("package ").append(packageName).append(";\n\n");
    FLOW_TASK_STAR_IMPORTS.forEach(p -> src.append("import ").append(p).append(".*;\n"));
    FLOW_TASK_IMPORTS.forEach(c -> src.append("import ").append(c.getName()).append(";\n"));
    for(final var imported : meta.getImports()) {
      final var isEngine = imported.startsWith(Parameter.class.getPackageName().replace(".model", "") + ".");
      final var isDefault = FLOW_TASK_IMPORTS.stream().anyMatch(c -> c.getName().equals(imported));
      if(!isEngine && !isDefault) {
        src.append("import ").append(imported).append(";\n");
      }
    }
    src.append("\n");
    final var classSrc = "public class " + meta.getClassName() + " {\n\n  " + meta.getBody() + "\n";
    return src + new EqualsRewriteVisitor(ft.getName(), classSrc).visitSource();
  }

  private static TypeName javaType(ValueType type) {
    switch(type) {
    case STRING: return TypeName.get(String.class);
    case INTEGER: return TypeName.get(Integer.class);
    case LONG: return TypeName.get(Long.class);
    case DECIMAL: return TypeName.get(BigDecimal.class);
    case BOOLEAN: return TypeName.get(Boolean.class);
    case DATE: return TypeName.get(LocalDate.class);
    case DATE_TIME: return TypeName.get(LocalDateTime.class);
    case OBJECT: return MAP_OF_OBJECTS;
    case ARRAY: return ParameterizedTypeName.get(List.class, Object.class);
    default: return OBJECT;
    }
  }

  private static TypeName javaType(Object value) {
    if(value instanceof com.ibm.icu.math.BigDecimal) {
      return TypeName.get(BigDecimal.class);
    }
    if(value instanceof Map) {
      return MAP_OF_OBJECTS;
    }
    if(value instanceof Collection) {
      return ParameterizedTypeName.get(List.class, Object.class);
    }
    final var isScalar = value instanceof String || value instanceof Number || value instanceof Boolean || value instanceof LocalDate || value instanceof LocalDateTime;
    return isScalar ? TypeName.get(value.getClass()) : OBJECT;
  }

  // Java source of a value the engine computed at compile time (decision outputs, mapping literals).
  private static CodeBlock literal(Object value) {
    if(value == null) {
      return CodeBlock.of("null");
    } else if(value instanceof String text) {
      return CodeBlock.of("$S", text);
    } else if(value instanceof Integer number) {
      return CodeBlock.of("$L", number);
    } else if(value instanceof Long number) {
      return CodeBlock.of("$LL", number);
    } else if(value instanceof Boolean bool) {
      return CodeBlock.of("$L", bool);
    } else if(value instanceof BigDecimal || value instanceof com.ibm.icu.math.BigDecimal) {
      return CodeBlock.of("new $T($S)", BigDecimal.class, value.toString());
    } else if(value instanceof Double number) {
      return CodeBlock.of("$Ld", number);
    } else if(value instanceof LocalDate date) {
      return CodeBlock.of("$T.parse($S)", LocalDate.class, date.toString());
    } else if(value instanceof LocalDateTime date) {
      return CodeBlock.of("$T.parse($S)", LocalDateTime.class, date.toString());
    } else if(value instanceof Map<?, ?> map) {
      final var entries = new ArrayList<CodeBlock>();
      map.forEach((k, v) -> entries.add(CodeBlock.of("$T.entry($S, $L)", Map.class, String.valueOf(k), literal(v))));
      return CodeBlock.of("$T.<$T, $T>ofEntries($L)", Map.class, String.class, Object.class, CodeBlock.join(entries, ", "));
    } else if(value instanceof Collection<?> list) {
      return CodeBlock.of("$T.<$T>asList($L)", Arrays.class, Object.class, CodeBlock.join(list.stream().map(JavaExport::literal).toList(), ", "));
    }
    throw new IllegalArgumentException("No Java literal for: " + value.getClass().getName() + " '" + value + "'");
  }

  // A value into a field of another type: the engine's conversions for scalars, a cast for anything else.
  private CodeBlock convert(Val value, TypeName target) {
    if(value == Val.NULL || target.equals(value.type()) || target.equals(OBJECT)) {
      return value.code();
    }
    final Map<TypeName, String> converters = Map.of(
        TypeName.get(String.class), "toStr", TypeName.get(Integer.class), "toInt", TypeName.get(Long.class), "toLong",
        TypeName.get(BigDecimal.class), "toDecimal", TypeName.get(Boolean.class), "toBool",
        TypeName.get(LocalDate.class), "toDate", TypeName.get(LocalDateTime.class), "toDateTime");
    if(converters.containsKey(target)) {
      return CodeBlock.of("$T.$N($L)", dt, converters.get(target), value.code());
    }
    return CodeBlock.of("($T) ($T) $L", target, Object.class, value.code());
  }

  private static TypeSpec.Builder pojo(String name, Collection<Field> fields, String javadoc) {
    final var type = TypeSpec.classBuilder(name)
        .addJavadoc(javadoc + "\n")
        .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
        .addAnnotation(Value.class)
        .addAnnotation(Builder.class);
    fields.forEach(f -> type.addField(f.type(), f.javaName()));
    return type;
  }

  // One decision table: Input / Output POJOs, rows in the engine's order (row order, then input-header order), one execute.
  private class DecisionVisitor {
    private final DecisionProgram program;
    private final ClassName className;
    private final ClassName input;
    private final ClassName output;
    private final ClassName row;
    private final boolean isFirst;
    private final List<DecisionRow> rows;
    private final Map<String, Field> inputs = new LinkedHashMap<>();
    private final Map<String, Field> outputs = new LinkedHashMap<>();

    private DecisionVisitor(DecisionProgram program, ClassName className) {
      this.program = program;
      this.className = className;
      this.input = className.nestedClass("Input");
      this.output = className.nestedClass("Output");
      this.row = className.nestedClass("Row");
      this.isFirst = program.getHitPolicy() == HitPolicy.FIRST;
      this.rows = program.getStatus() == ProgramStatus.UP ? program.getRows() : List.of();
      if(program.getStatus() != ProgramStatus.UP) {
        warnings.add("decision table '" + program.getName() + "': status " + program.getStatus() + ", generated without rows: it never matches, as in the engine");
      }
      visitInputs();
      visitOutputs();
      pojos.put(input, inputs.values().stream().map(f -> new Member(f.name(), f.javaName(), f.type(), true)).toList());
      pojos.put(output, outputs.values().stream().map(f -> new Member(f.name(), f.javaName(), f.type(), true)).toList());
    }

    // A column no cell reads is never converted by the engine, so it stays Object.
    private void visitInputs() {
      final Set<String> evaluated = new HashSet<>();
      rows.forEach(r -> r.getAccepts().forEach(a -> evaluated.add(a.getKey().getId())));
      final Set<String> used = new HashSet<>(RESERVED_FIELDS);
      for(final var header : program.getAst().getHeaders().getAcceptDefs()) {
        final var type = evaluated.contains(header.getId()) ? javaType(header.getValueType()) : OBJECT;
        inputs.put(header.getId(), new Field(header.getName(), unique(fieldName(header.getName()), used), type));
      }
    }

    // Output names in first-seen order, typed by their values; Object when rows disagree.
    private void visitOutputs() {
      final Map<String, TypeName> types = new LinkedHashMap<>();
      program.getAst().getHeaders().getReturnDefs().forEach(h -> types.putIfAbsent(h.getName(), null));
      for(final var r : rows) {
        for(final var returns : r.getReturns()) {
          types.merge(returns.getKey().getName(), javaType(returns.getValue()), (a, b) -> a.equals(b) ? a : OBJECT);
        }
      }
      final Set<String> used = new HashSet<>(RESERVED_FIELDS);
      types.forEach((name, type) -> outputs.put(name, new Field(name, unique(fieldName(name), used), type == null ? OBJECT : type)));
    }

    private Field inputByName(String name) {
      return inputs.values().stream().filter(f -> f.name().equals(name)).findFirst().orElse(null);
    }

    private TypeName resultType() {
      return isFirst ? output : ParameterizedTypeName.get(ClassName.get(List.class), output);
    }

    private TypeSpec visitDecisionTable() {
      final var inputType = pojo("Input", inputs.values(), "Input columns of '" + program.getName() + "'.").build();
      final var rowType = TypeSpec.classBuilder("Row")
          .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
          .addAnnotation(Value.class)
          .addField(ParameterizedTypeName.get(ClassName.get(Predicate.class), input), "matches")
          .addField(output, "output")
          .build();
      final var type = TypeSpec.classBuilder(className)
          .addJavadoc("Decision table '$L', hit policy $L: $L.\n", program.getName(), program.getHitPolicy(),
              isFirst ? "the first matching row gives the output" : "every matching row gives an output, in row order")
          .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
          .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
          .addType(inputType)
          .addType(pojo("Output", outputs.values(), "Output columns of one row; a column the row leaves empty is null.").build())
          .addType(rowType);
      visitRows(type);
      return type.addMethod(visitExecute()).build();
    }

    private void visitRows(TypeSpec.Builder type) {
      final var rowList = ParameterizedTypeName.get(ClassName.get(List.class), row);
      final var chunks = new ArrayList<List<DecisionRow>>();
      for(int index = 0; index < rows.size(); index += ROWS_PER_METHOD) {
        chunks.add(rows.subList(index, Math.min(rows.size(), index + ROWS_PER_METHOD)));
      }
      if(chunks.size() <= 1) {
        type.addField(FieldSpec.builder(rowList, "ROWS", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .initializer(visitRowList(chunks.isEmpty() ? List.of() : chunks.get(0))).build());
        return;
      }
      final var calls = new ArrayList<CodeBlock>();
      for(int index = 0; index < chunks.size(); index++) {
        type.addMethod(MethodSpec.methodBuilder("rows" + index).addModifiers(Modifier.PRIVATE, Modifier.STATIC).returns(rowList)
            .addStatement("return $L", visitRowList(chunks.get(index))).build());
        calls.add(CodeBlock.of("rows$L()", index));
      }
      type.addField(FieldSpec.builder(rowList, "ROWS", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
          .initializer("$T.of($L).flatMap($T::stream).toList()", Stream.class, CodeBlock.join(calls, ", "), List.class).build());
    }

    private CodeBlock visitRowList(List<DecisionRow> chunk) {
      if(chunk.isEmpty()) {
        return CodeBlock.of("$T.of()", List.class);
      }
      final var items = chunk.stream().map(r -> CodeBlock.of("\n    new $T(in -> $L,\n        $L)", row, visitConditions(r), visitOutput(r))).toList();
      return CodeBlock.of("$T.of($L)", List.class, CodeBlock.join(items, ","));
    }

    private CodeBlock visitConditions(DecisionRow r) {
      if(r.getAccepts().isEmpty()) {
        return CodeBlock.of("true");
      }
      return CodeBlock.join(r.getAccepts().stream().map(this::visitAccept).toList(), " && ");
    }

    // Output of one row; of two cells with the same name the later one wins, as in the engine.
    private CodeBlock visitOutput(DecisionRow r) {
      final Map<String, Object> values = new LinkedHashMap<>();
      r.getReturns().forEach(returns -> values.put(returns.getKey().getName(), returns.getValue()));
      final var code = CodeBlock.builder().add("$T.builder()", output);
      values.forEach((name, value) -> code.add(".$N($L)", outputs.get(name).javaName(), literal(value)));
      return code.add(".build()").build();
    }

    private MethodSpec visitExecute() {
      final var method = MethodSpec.methodBuilder("execute")
          .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
          .returns(resultType())
          .addParameter(input, "in");
      if(isFirst) {
        return method.addJavadoc("Output of the first row, in row order, whose cells all match; an empty output when none matches.\n")
            .beginControlFlow("for (final var row : ROWS)")
            .beginControlFlow("if (row.getMatches().test(in))")
            .addStatement("return row.getOutput()")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return $T.builder().build()", output)
            .build();
      }
      return method.addJavadoc("Outputs of every row whose cells all match, in row order; empty when none matches.\n")
          .addStatement("final var result = new $T<$T>()", ArrayList.class, output)
          .beginControlFlow("for (final var row : ROWS)")
          .beginControlFlow("if (row.getMatches().test(in))")
          .addStatement("result.add(row.getOutput())")
          .endControlFlow()
          .endControlFlow()
          .addStatement("return result")
          .build();
    }

    // One cell, following the engine's expression builders: same prefixes, same parsing, same fallback to text.
    private CodeBlock visitAccept(DecisionRowAccepts accept) {
      final var src = accept.getExpression().getSrc();
      final var header = accept.getKey();
      final var value = CodeBlock.of("in.$N()", inputs.get(header.getId()).getter());
      switch(accept.getExpression().getType()) {
      case STRING: return visitString(src, header.getValueType() == ValueType.STRING ? value : CodeBlock.of("$T.asString($L)", dt, value));
      case INTEGER: case LONG: case DECIMAL: return visitNumber(src, header.getValueType(), value);
      case BOOLEAN: return CodeBlock.of("$L.equals($L)", value, Boolean.parseBoolean(src));
      case DATE: case DATE_TIME: return visitDate(src, header.getValueType(), value);
      default: throw new IllegalStateException("decision table '" + program.getName() + "': no translation for " + accept.getExpression().getType());
      }
    }

    private CodeBlock visitString(String src, CodeBlock value) {
      if(src.indexOf("[") < 0) {
        return CodeBlock.of("$S.equals($L)", src, value);
      }
      final var items = new ArrayList<CodeBlock>();
      new JsonArray(src.substring(src.indexOf("["))).forEach(item -> items.add(item == null ? CodeBlock.of("($T) null", String.class) : CodeBlock.of("$S", item)));
      final var list = CodeBlock.join(items, ", ");
      if(src.startsWith("qin")) {
        return items.isEmpty() ? CodeBlock.of("false") : CodeBlock.of("$T.qin($L, $L)", dt, value, list);
      }
      if(items.size() == 1 && src.startsWith("in")) {
        return CodeBlock.of("$L.equals($L)", items.get(0), value);
      }
      final var contains = CodeBlock.of("$T.asList($L).contains($L)", Arrays.class, list, value);
      return src.startsWith("in") ? contains : CodeBlock.of("!$L", contains);
    }

    private CodeBlock visitNumber(String src, ValueType type, CodeBlock value) {
      if(!(src.startsWith("[") || src.startsWith("("))) {
        final var number = OperationNumber.parseNumber(src);
        final String operator;
        if(src.startsWith("<=")) {
          operator = "<=";
        } else if(src.startsWith("<")) {
          operator = "<";
        } else if(src.startsWith(">=")) {
          operator = ">=";
        } else if(src.startsWith(">")) {
          operator = ">";
        } else {
          operator = "==";
        }
        return visitCompare(value, operator, number, type);
      }
      final var segments = src.substring(1, src.length() - 1).split("\\..");
      return CodeBlock.of("($L && $L)",
          visitCompare(value, src.startsWith("[") ? ">=" : ">", segments[0], type),
          visitCompare(value, src.endsWith("]") ? "<=" : "<", segments[1], type));
    }

    // Integer and Long compare unboxed (a null value throws, as in the engine); equality with equals; decimals with compareTo.
    private CodeBlock visitCompare(CodeBlock value, String operator, String number, ValueType type) {
      if(type == ValueType.DECIMAL) {
        return CodeBlock.of("$L.compareTo(new $T($S)) $L 0", value, BigDecimal.class, new BigDecimal(number).toString(), operator);
      }
      final var constant = type == ValueType.LONG ? Long.parseLong(number) + "L" : String.valueOf(Integer.parseInt(number));
      return operator.equals("==") ? CodeBlock.of("$L.equals($L)", value, constant) : CodeBlock.of("$L $L $L", value, operator, constant);
    }

    private CodeBlock visitDate(String src, ValueType type, CodeBlock value) {
      if(src.startsWith("between")) {
        final var segments = src.substring(7).split("and");
        return CodeBlock.of("(!$L.isBefore($L) && !$L.isAfter($L))",
            value, visitDateConstant(segments[0].trim(), type), value, visitDateConstant(segments[1].trim(), type));
      } else if(src.startsWith("equals")) {
        return CodeBlock.of("$L.isEqual($L)", value, visitDateConstant(src.substring(6).trim(), type));
      } else if(src.startsWith("before")) {
        return CodeBlock.of("$L.isBefore($L)", value, visitDateConstant(src.substring(6).trim(), type));
      } else if(src.startsWith("after")) {
        return CodeBlock.of("$L.isAfter($L)", value, visitDateConstant(src.substring(5).trim(), type));
      }
      return CodeBlock.of("true");
    }

    // DATE keeps the first 10 characters; DATE_TIME is moved to the JVM zone, both as the engine does.
    private CodeBlock visitDateConstant(String date, ValueType type) {
      if(type == ValueType.DATE) {
        return CodeBlock.of("$T.parse($S)", LocalDate.class, date.length() > 10 ? date.substring(0, 10) : date);
      }
      return CodeBlock.of("$T.parse($S).withZoneSameInstant($T.systemDefault()).toLocalDateTime()", ZonedDateTime.class, date, ZoneId.class);
    }
  }

  private enum StepKind { DECISION, FLOW_TASK, RETURNS, EMPTY, FORM, SWITCH, MISSING }

  private sealed interface Item permits StepItem, SwitchItem, BackItem {}
  private record StepItem(String id) implements Item {}
  private record SwitchItem(String id, List<CaseItem> cases, String join) implements Item {}
  private record CaseItem(CaseStatement when, boolean isDefault, List<Item> body) {}
  private record BackItem(String from) implements Item {}

  // One step: what it calls, its result type, which earlier results it reads (`deps`, "" is the flow input).
  private static class Step {
    private final String id;
    private final OneTaskStatement task;
    private StepKind kind;
    private String name;
    private TypeName elementType = OBJECT;
    private boolean isRunList;
    private final List<String> deps = new ArrayList<>();
    private final Set<String> expandOver = new LinkedHashSet<>();
    private CodeBlock body;

    private Step(String id, OneTaskStatement task) {
      this.id = id;
      this.task = task;
    }

    private boolean isList() {
      return isRunList || !expandOver.isEmpty();
    }

    private TypeName runType() {
      return isRunList ? ParameterizedTypeName.get(ClassName.get(List.class), elementType) : elementType;
    }

    private TypeName varType() {
      return isList() ? ParameterizedTypeName.get(ClassName.get(List.class), elementType) : elementType;
    }

    private boolean isCalled() {
      return kind != StepKind.EMPTY && kind != StepKind.SWITCH;
    }
  }

  // Mapping context: in a step method, references become parameters; in execute, the variables as they are.
  private static class Ctx {
    private final Step step;
    private final Set<String> deps = new LinkedHashSet<>();
    private final Set<String> expandOver = new LinkedHashSet<>();

    private Ctx(Step step) {
      this.step = step;
    }
  }

  // One flow: execute(Input) calls the steps in flow order, one method per step; a switch is if / else if.
  private class FlowVisitor {
    private static final String INPUT = "";
    private final FlowProgram flow;
    private final ClassName className;
    private final ClassName input;
    private final ClassName output;
    private final Map<String, OneTaskStatement> tasks = new LinkedHashMap<>();
    private final Map<String, Field> inputFields = new LinkedHashMap<>();
    private final Map<String, Field> outputFields = new LinkedHashMap<>();
    private final Map<String, Step> steps = new LinkedHashMap<>();
    private final Set<String> nullable = new HashSet<>();
    private final Set<String> usedNames = new HashSet<>(List.of("input", "output", "execute", "in", "i", "result", "builder", "source"));
    private final Set<String> usedInputFields = new HashSet<>(RESERVED_FIELDS);
    private final Set<String> usedOutputFields = new HashSet<>(RESERVED_FIELDS);
    private final List<String> topo = new ArrayList<>();
    private final List<String> required = new ArrayList<>();
    private boolean isOutputList;
    private int returnsCount;

    private FlowVisitor(FlowProgram flow, ClassName className) {
      this.flow = flow;
      this.className = className;
      this.input = className.nestedClass("Input");
      this.output = className.nestedClass("Output");
    }

    private TypeSpec visitFlow() {
      final var inputs = (InputsStatement) flow.getAst().getStatement();
      final ManyTasksStatement many = inputs.getNext();
      many.getTasks().forEach((id, task) -> {
        if(task != null) {
          tasks.put(id, task);
        }
      });
      for(final var p : inputs.getParameters()) {
        inputFields.put(p.getName(), new Field(p.getName(), unique(fieldName(p.getName()), usedInputFields), javaType(p.getValueType())));
        if(p.isRequired()) {
          required.add(p.getName());
        }
      }
      if(!flow.getErrors().isEmpty()) {
        warnings.add("flow '" + flow.getName() + "': has " + flow.getErrors().size() + " compile errors; the engine refuses to run it");
      }
      final var first = many.getNext() instanceof PointerStatement pointer ? pointer.getTask() : null;
      visitTopo(first, new HashSet<>());
      final var items = new ArrayList<Item>();
      visitStructure(first, Set.of(), false, items);
      tasks.keySet().forEach(this::visitStep);

      final var type = TypeSpec.classBuilder(className)
          .addJavadoc("Flow '$L'.\n", flow.getName())
          .addModifiers(Modifier.PUBLIC)
          .addType(pojo("Input", inputFields.values(), "Inputs of the flow.").build());
      if(returnsCount > 0) {
        type.addType(pojo("Output", outputFields.values(), "What the flow returns.").build());
      }
      type.addMethod(visitExecute(items));
      for(final var id : topo) {
        final var step = steps.get(id);
        if(step != null && step.body != null) {
          type.addMethod(visitStepMethod(step));
        }
      }
      return type.build();
    }

    private void visitTopo(OneTaskStatement task, Set<String> seen) {
      if(task == null || !seen.add(task.getId())) {
        return;
      }
      visitTargets(task).forEach(t -> visitTopo(t, seen));
      topo.add(0, task.getId());
    }

    private List<OneTaskStatement> visitTargets(OneTaskStatement task) {
      final var result = new ArrayList<OneTaskStatement>();
      final var then = task.getThen();
      if(then instanceof SwitchStatement sw) {
        sw.getCases().forEach(c -> {
          if(c.getThen() instanceof PointerStatement p && p.getTask() != null) {
            result.add(p.getTask());
          }
        });
      } else if(then instanceof PointerStatement p && p.getTask() != null) {
        result.add(p.getTask());
      }
      return result;
    }

    private Set<String> visitReachable(OneTaskStatement task) {
      final var result = new LinkedHashSet<String>();
      final var todo = new ArrayList<OneTaskStatement>();
      if(task != null) {
        todo.add(task);
      }
      while(!todo.isEmpty()) {
        final var next = todo.remove(todo.size() - 1);
        if(result.add(next.getId())) {
          todo.addAll(visitTargets(next));
        }
      }
      return result;
    }

    // Where all branches of a switch meet again: the earliest step that every path of every case passes before the flow
    // ends; null when there is none. A switch with no matching case returns early, so it doesn't count as an end.
    private String visitJoin(SwitchStatement sw) {
      final var targets = new ArrayList<OneTaskStatement>();
      for(final var c : sw.getCases()) {
        final var target = c.getThen() instanceof PointerStatement p ? p.getTask() : null;
        if(target == null) {
          return null;
        }
        targets.add(target);
      }
      Set<String> common = null;
      for(final var target : targets) {
        final var reachable = visitReachable(target);
        if(common == null) {
          common = new HashSet<>(reachable);
        } else {
          common.retainAll(reachable);
        }
      }
      for(final var id : topo) {
        if(common != null && common.contains(id) && targets.stream().noneMatch(t -> isEndReachable(t, id, new HashSet<>()))) {
          return id;
        }
      }
      return null;
    }

    // True when the flow can end from `task` without passing `blocked`.
    private boolean isEndReachable(OneTaskStatement task, String blocked, Set<String> seen) {
      if(task.getId().equals(blocked) || !seen.add(task.getId())) {
        return false;
      }
      final var then = task.getThen();
      if(then instanceof SwitchStatement sw) {
        for(final var c : sw.getCases()) {
          if(!(c.getThen() instanceof PointerStatement p) || p.getTask() == null || isEndReachable(p.getTask(), blocked, seen)) {
            return true;
          }
        }
        return false;
      }
      if(then instanceof PointerStatement p && p.getTask() != null) {
        return isEndReachable(p.getTask(), blocked, seen);
      }
      return true;
    }

    private void visitStructure(OneTaskStatement start, Set<String> stops, boolean isBranch, List<Item> out) {
      var task = start;
      while(task != null && !stops.contains(task.getId())) {
        if(isBranch) {
          nullable.add(task.getId());
        }
        final var then = task.getThen();
        if(then instanceof SwitchStatement sw) {
          final var join = visitJoin(sw);
          final var innerStops = new HashSet<>(stops);
          if(join != null) {
            innerStops.add(join);
          }
          final var cases = new ArrayList<CaseItem>();
          for(final var c : sw.getCases()) {
            final var body = new ArrayList<Item>();
            visitNext(c.getThen(), task.getId(), innerStops, body);
            final var src = c.getWhen() == null ? "true" : c.getWhen().getSrc();
            cases.add(new CaseItem(c, src.trim().equals("true"), body));
          }
          out.add(new SwitchItem(task.getId(), cases, join));
          task = join == null ? null : tasks.get(join);
          continue;
        }
        out.add(new StepItem(task.getId()));
        if(then instanceof PointerStatement p && p.getTask() == null) {
          out.add(new BackItem(task.getId()));
          return;
        }
        task = then instanceof PointerStatement p ? p.getTask() : null;
      }
    }

    private void visitNext(NextStatement next, String from, Set<String> stops, List<Item> out) {
      if(next instanceof PointerStatement p) {
        if(p.getTask() == null) {
          out.add(new BackItem(from));
          return;
        }
        visitStructure(p.getTask(), stops, true, out);
      }
    }

    private Step visitStep(String id) {
      if(steps.containsKey(id)) {
        return steps.get(id);
      }
      final var task = tasks.get(id);
      final var step = new Step(id, task);
      steps.put(id, step);
      step.name = unique(fieldName(id), usedNames);
      if(task.getThen() != null && task.getThen().getType() == StatementType.BODY_SWITCH) {
        step.kind = StepKind.SWITCH;
        return step;
      }
      final var body = task.getBody();
      switch(body.getType()) {
      case BODY_EMPTY: step.kind = StepKind.EMPTY; break;
      case BODY_DECISION_TABLE: visitDecisionStep(step, (DecisionTableStatement) body); break;
      case BODY_FLOW_TASK: visitFlowTaskStep(step, (FlowTaskStatement) body); break;
      case BODY_RETURNS: visitReturnsStep(step, (ReturnsStatement) body); break;
      default:
        step.kind = StepKind.FORM;
        warnings.add("flow '" + flow.getName() + "': step '" + id + "' is a form step, which needs the Dialob runtime; it throws");
        step.body = CodeBlock.of("throw new $T($S);\n", UnsupportedOperationException.class, "form step '" + id + "' needs the Dialob runtime");
      }
      return step;
    }

    private void visitDecisionStep(Step step, DecisionTableStatement statement) {
      final var model = decisionModels.get(statement.getDecisionTableName());
      if(model == null) {
        visitMissing(step, "decision table '" + statement.getDecisionTableName() + "'");
        return;
      }
      step.kind = StepKind.DECISION;
      step.elementType = model.output;
      step.isRunList = statement.isCollection();
      final var ctx = new Ctx(step);
      final var body = CodeBlock.builder();
      visitInput(ctx, statement.getMapping(), model.input, true, body);
      final var call = CodeBlock.of("$T.execute(in)", model.className);
      final CodeBlock result;
      if(model.isFirst) {
        result = step.isRunList ? CodeBlock.of("$T.of($L)", List.class, call) : call;
      } else {
        result = step.isRunList ? call : CodeBlock.of("$L.stream().findFirst().orElse($T.builder().build())", call, model.output);
      }
      step.body = body.addStatement("return $L", result).build();
      visitDeps(step, ctx);
    }

    /**
     * Declares `in` of the target POJO from a step's mapping: named mappings into same-named members; an object input
     * (`inputs: x`) is the POJO itself when its type is the target's, else its same-named members are copied.
     * DT inputs are built with their Lombok builder, flow-task beans by setting their fields.
     */
    private void visitInput(Ctx ctx, MappingStatement mapping, TypeName target, boolean isBuilder, CodeBlock.Builder body) {
      final var members = pojos.getOrDefault(target, List.of());
      final Map<String, Val> values = new LinkedHashMap<>();
      mapping.getAssignments().forEach((name, source) -> values.put(name, visitSource(ctx, mapping, name, source)));
      Val source = null;
      if(!mapping.getDeconstructors().isEmpty()) {
        if(mapping.getDeconstructors().size() > 1) {
          warnings.add("flow '" + flow.getName() + "': step '" + ctx.step.id + "' copies several object inputs; only the first is used");
        }
        source = visitObjectSource(ctx, mapping.getDeconstructors().get(0), target);
        if(source.type().equals(target) && values.isEmpty()) {
          body.addStatement("final var in = $L != null ? $L : $L", source.code(), source.code(),
              isBuilder ? CodeBlock.of("$T.builder().build()", target) : CodeBlock.of("new $T()", target));
          return;
        }
        body.addStatement("final var source = $L", source.code());
      }
      final var sourceMembers = source == null ? List.<Member>of() : pojos.getOrDefault(source.type(), List.of());
      if(source != null && sourceMembers.isEmpty()) {
        warnings.add("flow '" + flow.getName() + "': step '" + ctx.step.id + "' copies an object input whose fields aren't known; they are left out");
      }
      for(final var name : values.keySet()) {
        if(members.stream().noneMatch(m -> m.name().equals(name)) && !isBuilder) {
          warnings.add("flow '" + flow.getName() + "': step '" + ctx.step.id + "' maps '" + name + "', which " + target + " has no field for; the engine fails the step");
          body.addStatement("throw new $T($S)", IllegalArgumentException.class, "Unrecognized field \"" + name + "\"");
          return;
        }
      }
      final var assignments = new ArrayList<CodeBlock>();
      for(final var member : members) {
        final CodeBlock value;
        if(values.containsKey(member.name())) {
          value = convert(values.get(member.name()), member.type());
        } else {
          final var from = sourceMembers.stream().filter(m -> m.name().equals(member.name())).findFirst().orElse(null);
          if(from == null) {
            continue;
          }
          value = convert(new Val(CodeBlock.of("source == null ? null : $L", from.read(CodeBlock.of("source"))), from.type()), member.type());
        }
        assignments.add(isBuilder ? CodeBlock.of("\n    .$N($L)", member.javaName(), value) : CodeBlock.of("in.$N = $L", member.javaName(), value));
      }
      if(isBuilder) {
        body.addStatement("final var in = $T.builder()$L\n    .build()", target, CodeBlock.join(assignments, ""));
      } else {
        body.addStatement("final var in = new $T()", target);
        assignments.forEach(a -> body.addStatement("$L", a));
      }
    }

    // An object flow input has no shape of its own: it takes the type of the first step that consumes it.
    private Val visitObjectSource(Ctx ctx, String name, TypeName target) {
      final var field = inputFields.get(name);
      if(field != null && field.type().equals(MAP_OF_OBJECTS)) {
        inputFields.put(name, new Field(field.name(), field.javaName(), target));
      }
      return visitPath(ctx, name);
    }

    private void visitBean(Class<?> type, TypeName typeName) {
      if(pojos.containsKey(typeName)) {
        return;
      }
      final var members = new ArrayList<Member>();
      for(var current = type; current != null && current != Object.class; current = current.getSuperclass()) {
        for(final var field : current.getDeclaredFields()) {
          // Groovy adds transient bookkeeping fields (metaClass) and `$` fields that the source doesn't have.
          final var isSourceField = !java.lang.reflect.Modifier.isStatic(field.getModifiers()) && !java.lang.reflect.Modifier.isTransient(field.getModifiers())
              && !field.isSynthetic() && !field.getName().contains("$");
          if(isSourceField) {
            members.add(new Member(field.getName(), field.getName(), TypeName.get(field.getType()).box(), false));
          }
        }
      }
      pojos.put(typeName, members);
    }

    private void visitFlowTaskStep(Step step, FlowTaskStatement statement) {
      final var ft = flowTasks.get(statement.getFlowTaskName());
      final var className = flowTaskClasses.get(statement.getFlowTaskName());
      if(ft == null || className == null) {
        visitMissing(step, "flow task '" + statement.getFlowTaskName() + "'");
        return;
      }
      step.kind = StepKind.FLOW_TASK;
      final var returns = ft.getAst().getReturnDef1();
      step.elementType = returns == null || returns.getBeanType() == null ? OBJECT : beanType(className, returns.getBeanType());
      if(returns != null && returns.getBeanType() != null) {
        visitBean(returns.getBeanType(), step.elementType);
      }
      final var ctx = new Ctx(step);
      final var body = CodeBlock.builder();
      final var args = new ArrayList<CodeBlock>();
      final var params = new ArrayList<Parameter>();
      if(ft.getExecutorType() != FlowTaskPropType.TYPE_0) {
        params.add(ft.getTypeDef0());
      }
      if(ft.getExecutorType() == FlowTaskPropType.TYPE_2) {
        params.add(ft.getTypeDef1());
      }
      for(final var param : params) {
        final var type = param.getBeanType();
        if(type != null && type.isAssignableFrom(io.resys.limaone.program.Runtime.class)) {
          args.add(CodeBlock.of("$T.INSTANCE", runtime));
          continue;
        }
        final var beanType = type == null ? OBJECT : beanType(className, type);
        if(type != null) {
          visitBean(type, beanType);
        }
        visitInput(ctx, statement.getMapping(), beanType, false, body);
        args.add(CodeBlock.of("in"));
      }
      step.body = body.addStatement("return $T.$N.execute($L)", services, constantName(className.simpleName()), CodeBlock.join(args, ", ")).build();
      visitDeps(step, ctx);
    }

    private void visitReturnsStep(Step step, ReturnsStatement statement) {
      step.kind = StepKind.RETURNS;
      step.elementType = output;
      step.isRunList = statement.isCollection();
      returnsCount++;
      final var ctx = new Ctx(step);
      final var mapping = statement.getMapping();
      if(!mapping.getDeconstructors().isEmpty()) {
        warnings.add("flow '" + flow.getName() + "': returns step '" + step.id + "' copies an object input; its fields are left out");
      }
      final var builder = CodeBlock.builder().add("$T.builder()", output);
      mapping.getAssignments().forEach((target, source) -> {
        final var value = visitSource(ctx, mapping, target, source);
        final var field = outputFields.computeIfAbsent(target, t -> new Field(t, unique(fieldName(t), usedOutputFields), value.type()));
        if(!field.type().equals(value.type()) && !field.type().equals(OBJECT)) {
          outputFields.put(target, new Field(field.name(), field.javaName(), OBJECT));
        }
        builder.add("\n    .$N($L)", field.javaName(), value.code());
      });
      final var result = builder.add("\n    .build()").build();
      step.body = CodeBlock.builder().addStatement("return $L", step.isRunList ? CodeBlock.of("$T.of($L)", List.class, result) : result).build();
      if(step.isList()) {
        isOutputList = true;
      }
      visitDeps(step, ctx);
    }

    private void visitMissing(Step step, String what) {
      step.kind = StepKind.MISSING;
      warnings.add("flow '" + flow.getName() + "': step '" + step.id + "' calls " + what + ", which wasn't added or isn't UP; it throws");
      step.body = CodeBlock.of("throw new $T($S);\n", UnsupportedOperationException.class, what + " is not part of the export");
    }

    private void visitDeps(Step step, Ctx ctx) {
      step.deps.addAll(ctx.deps);
      step.expandOver.addAll(ctx.expandOver);
      if(step.kind == StepKind.RETURNS && step.isList()) {
        isOutputList = true;
      }
    }

    private TypeName beanType(ClassName flowTask, Class<?> type) {
      if(type.getEnclosingClass() != null && !type.getName().startsWith("java.")) {
        return flowTask.nestedClass(type.getSimpleName());
      }
      return TypeName.get(type);
    }

    private java.lang.reflect.Field beanField(Class<?> type, String name) {
      for(var current = type; current != null && current != Object.class; current = current.getSuperclass()) {
        for(final var field : current.getDeclaredFields()) {
          if(field.getName().equals(name)) {
            return field;
          }
        }
      }
      return null;
    }

    private Val visitSource(Ctx ctx, MappingStatement mapping, String target, String source) {
      if("__get_from_literal".equals(source)) {
        final var value = mapping.getLiteralValue().get(target);
        return new Val(literal(value), value == null ? OBJECT : javaType(value));
      }
      return visitPath(ctx, source);
    }

    // A dotted path at generation time: flow input, an earlier step's result, then map keys; unknown names become inputs.
    private Val visitPath(Ctx ctx, String path) {
      final var segments = path.split("\\.");
      final var first = segments[0];
      Val value;
      int next = 1;
      // A bare name of a step that has no result is read from the flow input, as the engine does.
      final var isInput = inputFields.containsKey(first) || !tasks.containsKey(first)
          || (segments.length == 1 && !visitStep(first).isCalled());
      if(isInput) {
        final var field = inputFields.computeIfAbsent(first, n -> new Field(n, unique(fieldName(n), usedInputFields), OBJECT));
        if(ctx != null) {
          ctx.deps.add(INPUT);
        }
        value = new Val(CodeBlock.of("input.$N()", field.getter()), field.type());
      } else {
        final var step = visitStep(first);
        if(!step.isCalled()) {
          return Val.NULL;
        }
        final var isElement = step.isList() && segments.length > 1;
        if(ctx == null && isElement) {
          warnings.add("flow '" + flow.getName() + "': switch reads '" + path + "' from a list step; read as null");
          return Val.NULL;
        }
        if(ctx != null) {
          ctx.deps.add(first);
          if(isElement) {
            ctx.expandOver.add(first);
          }
        }
        if(segments.length == 1) {
          return new Val(CodeBlock.of("$N", step.name), step.varType());
        }
        final var name = segments[1];
        next = 2;
        if(name.startsWith("_") && (step.kind == StepKind.DECISION || step.kind == StepKind.FLOW_TASK)) {
          final var mapping = mappingOf(step.task);
          final var source = mapping == null ? null : mapping.getAssignments().get(name.substring(1));
          if(source == null) {
            return Val.NULL;
          }
          final var rest = String.join(".", Arrays.copyOfRange(segments, 2, segments.length));
          final var resolved = visitSource(ctx, mapping, name.substring(1), source);
          return rest.isEmpty() || "__get_from_literal".equals(source) ? resolved : visitPath(ctx, source + "." + rest);
        }
        value = visitField(step, name);
        if(value == Val.NULL) {
          return value;
        }
        if(!isElement && nullable.contains(first)) {
          value = new Val(CodeBlock.of("($N == null ? null : $L)", step.name, value.code()), value.type());
        }
      }
      for(int index = next; index < segments.length; index++) {
        final var segment = segments[index];
        final var member = pojos.getOrDefault(value.type(), List.of()).stream().filter(m -> m.name().equals(segment)).findFirst().orElse(null);
        if(member == null) {
          warnings.add("flow '" + flow.getName() + "': '" + path + "' reads '" + segment + "' from " + value.type() + ", which has no such member; read as null");
          return Val.NULL;
        }
        value = new Val(CodeBlock.of("($L == null ? null : $L)", value.code(), member.read(value.code())), member.type());
      }
      return value;
    }

    private Val visitField(Step step, String name) {
      switch(step.kind) {
      case DECISION: {
        final var model = decisionModels.get(((DecisionTableStatement) step.task.getBody()).getDecisionTableName());
        final var field = model.outputs.get(name);
        return field == null ? Val.NULL : new Val(CodeBlock.of("$N.$N()", step.name, field.getter()), field.type());
      }
      case FLOW_TASK: {
        final var ft = flowTasks.get(((FlowTaskStatement) step.task.getBody()).getFlowTaskName());
        final var returns = ft.getAst().getReturnDef1();
        final var field = returns == null || returns.getBeanType() == null ? null : beanField(returns.getBeanType(), name);
        return field == null ? Val.NULL : new Val(CodeBlock.of("$N.$N", step.name, name), TypeName.get(field.getType()).box());
      }
      case RETURNS: {
        final var field = outputFields.get(name);
        return field == null ? Val.NULL : new Val(CodeBlock.of("$N.$N()", step.name, field.getter()), field.type());
      }
      default:
        return Val.NULL;
      }
    }

    private MappingStatement mappingOf(OneTaskStatement task) {
      if(task.getBody() instanceof DecisionTableStatement d) {
        return d.getMapping();
      }
      if(task.getBody() instanceof FlowTaskStatement f) {
        return f.getMapping();
      }
      return null;
    }

    private MethodSpec visitStepMethod(Step step) {
      final var method = MethodSpec.methodBuilder(step.name)
          .addModifiers(Modifier.PRIVATE)
          .addJavadoc("Step '$L'.\n", step.id)
          .returns(step.runType());
      for(final var dep : step.deps) {
        if(dep.equals(INPUT)) {
          method.addParameter(input, "input");
          continue;
        }
        final var source = steps.get(dep);
        method.addParameter(ParameterSpec.builder(step.expandOver.contains(dep) ? source.elementType : source.varType(), source.name).build());
      }
      return method.addCode(step.body).build();
    }

    private TypeName returnType() {
      if(returnsCount == 0) {
        return TypeName.VOID;
      }
      return isOutputList ? ParameterizedTypeName.get(ClassName.get(List.class), output) : output;
    }

    private MethodSpec visitExecute(List<Item> items) {
      final var code = CodeBlock.builder();
      for(final var name : required) {
        code.addStatement("$T.requireNonNull(input.$N(), $S)", Objects.class, inputFields.get(name).getter(), name + " is required");
      }
      for(final var id : topo) {
        final var step = steps.get(id);
        if(step != null && step.isCalled() && step.kind != StepKind.RETURNS && nullable.contains(id)) {
          code.addStatement("$T $N = null", step.varType(), step.name);
        }
      }
      final var isDirectReturn = returnsCount == 1 && !items.isEmpty() && items.stream().noneMatch(i -> i instanceof SwitchItem)
          && items.get(items.size() - 1) instanceof StepItem last && steps.get(last.id()).kind == StepKind.RETURNS;
      if(returnsCount > 0 && !isDirectReturn) {
        code.addStatement("$T output = null", returnType());
      }
      final var isTerminated = visitItems(items, code, isDirectReturn);
      if(returnsCount > 0 && !isDirectReturn && !isTerminated) {
        code.addStatement("return output");
      }
      return MethodSpec.methodBuilder("execute")
          .addJavadoc("Runs the steps of '$L' in flow order.\n", flow.getName())
          .addModifiers(Modifier.PUBLIC)
          .returns(returnType())
          .addParameter(input, "input")
          .addCode(code.build())
          .build();
    }

    // Returns true when the items end in a throw, so nothing may follow them.
    private boolean visitItems(List<Item> items, CodeBlock.Builder code, boolean isDirectReturn) {
      for(final var item : items) {
        if(item instanceof BackItem back) {
          warnings.add("flow '" + flow.getName() + "': '" + back.from() + "' points back to a step on its own path; the generated code throws there");
          code.addStatement("throw new $T($S)", IllegalStateException.class, "'" + back.from() + "' points back to a step on its own path");
          return true;
        } else if(item instanceof SwitchItem sw) {
          visitSwitch(sw, code);
        } else if(item instanceof StepItem si) {
          visitCall(steps.get(si.id()), code, isDirectReturn && item == items.get(items.size() - 1));
        }
      }
      return false;
    }

    private void visitSwitch(SwitchItem sw, CodeBlock.Builder code) {
      if(!sw.cases().isEmpty() && sw.cases().get(0).isDefault()) {
        visitItems(sw.cases().get(0).body(), code, false);
        return;
      }
      var isFirst = true;
      var hasDefault = false;
      for(final var c : sw.cases()) {
        if(c.isDefault()) {
          hasDefault = true;
          code.nextControlFlow("else");
        } else {
          final var condition = visitCondition(sw.id(), c.when());
          if(isFirst) {
            code.beginControlFlow("if ($L)", condition);
          } else {
            code.nextControlFlow("else if ($L)", condition);
          }
        }
        isFirst = false;
        if(c.body().isEmpty()) {
          code.add("// continues at $L\n", sw.join() == null ? "the end" : "'" + sw.join() + "'");
        } else {
          visitItems(c.body(), code, false);
        }
        if(hasDefault) {
          break;
        }
      }
      if(!hasDefault) {
        code.nextControlFlow("else");
        code.add("// no case matched: the flow ends here\n");
        code.addStatement(returnsCount == 0 ? "return" : "return null");
      }
      code.endControlFlow();
    }

    private void visitCall(Step step, CodeBlock.Builder code, boolean isReturn) {
      if(!step.isCalled()) {
        code.add("// step '$L': no body\n", step.id);
        return;
      }
      final var target = step.kind == StepKind.RETURNS ? "output" : step.name;
      final var isDeclared = step.kind == StepKind.RETURNS || nullable.contains(step.id);
      if(step.expandOver.isEmpty()) {
        final var call = CodeBlock.of("$N($L)", step.name, visitArgs(step, false));
        if(isReturn) {
          code.addStatement("return $L", call);
        } else if(step.kind == StepKind.RETURNS && isOutputList && !step.isList()) {
          code.addStatement("output = $T.of($L)", List.class, call);
        } else if(isDeclared) {
          code.addStatement("$N = $L", target, call);
        } else {
          code.addStatement("final var $N = $L", target, call);
        }
        return;
      }
      final var over = steps.get(step.expandOver.iterator().next());
      if(isDeclared && !isReturn) {
        code.addStatement("$N = new $T<>()", target, ArrayList.class);
      } else {
        code.addStatement("final $T $N = new $T<>()", step.varType(), target, ArrayList.class);
      }
      code.beginControlFlow("for (int i = 0; i < $N.size(); i++)", over.name)
          .addStatement("$N.$N($N($L))", target, step.isRunList ? "addAll" : "add", step.name, visitArgs(step, true))
          .endControlFlow();
      if(isReturn) {
        code.addStatement("return $N", target);
      }
    }

    private CodeBlock visitArgs(Step step, boolean isLoop) {
      final var args = new ArrayList<CodeBlock>();
      for(final var dep : step.deps) {
        if(dep.equals(INPUT)) {
          args.add(CodeBlock.of("input"));
          continue;
        }
        final var source = steps.get(dep);
        args.add(isLoop && step.expandOver.contains(dep) ? CodeBlock.of("$N.get(i)", source.name) : CodeBlock.of("$N", source.name));
      }
      return CodeBlock.join(args, ", ");
    }

    private CodeBlock visitCondition(String switchId, CaseStatement when) {
      final var src = when.getWhen().getSrc();
      try {
        final var expression = (SpelExpression) new SpelExpressionParser().parseExpression(src);
        return visitBoolean(expression.getAST());
      } catch(Exception e) {
        warnings.add("flow '" + flow.getName() + "': switch '" + switchId + "' case '" + src + "' not translated: " + e.getMessage());
        return CodeBlock.of("false /* not translated: $L */", src.replace("*/", "* /"));
      }
    }

    private CodeBlock visitBoolean(SpelNode node) {
      if(node instanceof OpEQ) {
        return CodeBlock.of("$T.equals($L, $L)", Objects.class, visitValue(node.getChild(0)).code(), visitValue(node.getChild(1)).code());
      } else if(node instanceof OpNE) {
        return CodeBlock.of("!$T.equals($L, $L)", Objects.class, visitValue(node.getChild(0)).code(), visitValue(node.getChild(1)).code());
      } else if(node instanceof OpLT) {
        return visitCompare(node, "<", "lt");
      } else if(node instanceof OpLE) {
        return visitCompare(node, "<=", "lte");
      } else if(node instanceof OpGT) {
        return visitCompare(node, ">", "gt");
      } else if(node instanceof OpGE) {
        return visitCompare(node, ">=", "gte");
      } else if(node instanceof OpAnd) {
        return CodeBlock.of("($L && $L)", visitBoolean(node.getChild(0)), visitBoolean(node.getChild(1)));
      } else if(node instanceof OpOr) {
        return CodeBlock.of("($L || $L)", visitBoolean(node.getChild(0)), visitBoolean(node.getChild(1)));
      } else if(node instanceof OperatorNot) {
        return CodeBlock.of("!$L", visitBoolean(node.getChild(0)));
      } else if(node instanceof BooleanLiteral literal) {
        return CodeBlock.of("$L", literal.getLiteralValue().getValue());
      }
      return CodeBlock.of("$T.TRUE.equals($L)", Boolean.class, visitValue(node).code());
    }

    // Two typed numbers of the same type compare inline, null never smaller or greater; anything else through Flows.
    private CodeBlock visitCompare(SpelNode node, String operator, String method) {
      final var left = visitValue(node.getChild(0));
      final var right = visitValue(node.getChild(1));
      final var isNumber = left.type().equals(right.type()) && left.type().box().isBoxedPrimitive() && !left.type().box().equals(TypeName.get(Boolean.class));
      if(!isNumber) {
        return CodeBlock.of("$T.$N($L, $L)", flowsHelper, method, left.code(), right.code());
      }
      final var checks = new ArrayList<CodeBlock>();
      if(!(node.getChild(0) instanceof org.springframework.expression.spel.ast.Literal)) {
        checks.add(CodeBlock.of("$L != null", left.code()));
      }
      if(!(node.getChild(1) instanceof org.springframework.expression.spel.ast.Literal)) {
        checks.add(CodeBlock.of("$L != null", right.code()));
      }
      checks.add(CodeBlock.of("$L $L $L", left.code(), operator, right.code()));
      return CodeBlock.of("($L)", CodeBlock.join(checks, " && "));
    }

    private Val visitValue(SpelNode node) {
      if(node instanceof NullLiteral) {
        return Val.NULL;
      } else if(node instanceof StringLiteral literal) {
        return new Val(CodeBlock.of("$S", literal.getLiteralValue().getValue()), TypeName.get(String.class));
      } else if(node instanceof IntLiteral literal) {
        return new Val(CodeBlock.of("$L", literal.getLiteralValue().getValue()), TypeName.get(Integer.class));
      } else if(node instanceof BooleanLiteral literal) {
        return new Val(CodeBlock.of("$L", literal.getLiteralValue().getValue()), TypeName.get(Boolean.class));
      } else if(node instanceof LongLiteral literal) {
        return new Val(CodeBlock.of("$LL", literal.getLiteralValue().getValue()), TypeName.get(Long.class));
      } else if(node instanceof RealLiteral literal) {
        return new Val(CodeBlock.of("$Ld", literal.getLiteralValue().getValue()), TypeName.get(Double.class));
      } else if(node instanceof FloatLiteral literal) {
        return new Val(CodeBlock.of("$Lf", literal.getLiteralValue().getValue()), TypeName.get(Float.class));
      } else if(node instanceof PropertyOrFieldReference ref) {
        return visitPath(null, ref.getName());
      } else if(node instanceof CompoundExpression) {
        final var names = new ArrayList<String>();
        for(int index = 0; index < node.getChildCount(); index++) {
          if(!(node.getChild(index) instanceof PropertyOrFieldReference ref)) {
            throw new IllegalArgumentException("unsupported: " + node.toStringAST());
          }
          names.add(ref.getName());
        }
        return visitPath(null, String.join(".", names));
      } else if(node instanceof OpEQ || node instanceof OpNE || node instanceof OpLT || node instanceof OpLE || node instanceof OpGT
          || node instanceof OpGE || node instanceof OpAnd || node instanceof OpOr || node instanceof OperatorNot) {
        return new Val(visitBoolean(node), TypeName.get(Boolean.class));
      }
      throw new IllegalArgumentException("unsupported: " + node.getClass().getSimpleName() + " " + node.toStringAST());
    }
  }

  // Rewrites `a == b` / `a != b` in a copied flow task to Objects.equals, located by the Groovy parser.
  private class EqualsRewriteVisitor {
    private final String name;
    private final String src;

    private record Replacement(int start, int end, String text) {}

    private EqualsRewriteVisitor(String name, String src) {
      this.name = name;
      this.src = src;
    }

    private String visitSource() {
      final List<BinaryExpression> found = new ArrayList<>();
      try {
        final var unit = new CompilationUnit();
        unit.addSource(name + ".groovy", src);
        unit.compile(Phases.CONVERSION);
        final var visitor = new ClassCodeVisitorSupport() {
          @Override
          protected SourceUnit getSourceUnit() {
            return null;
          }
          @Override
          public void visitBinaryExpression(BinaryExpression expression) {
            final var operation = expression.getOperation().getText();
            if(operation.equals("==") || operation.equals("!=")) {
              found.add(expression);
            }
            super.visitBinaryExpression(expression);
          }
        };
        unit.getAST().getModules().forEach(module -> module.getClasses().forEach(visitor::visitClass));
      } catch(Exception e) {
        warnings.add("flow task '" + name + "': source not parsed, `==` not rewritten: " + e.getMessage());
        return src;
      }
      final var lineStarts = visitLineStarts();
      final List<Replacement> replacements = new ArrayList<>();
      for(final var expression : found) {
        final var left = expression.getLeftExpression();
        final var right = expression.getRightExpression();
        if(left.getLineNumber() < 1 || right.getLastLineNumber() < 1) {
          warnings.add("flow task '" + name + "': `" + expression.getText() + "` has no source position, rewrite it by hand");
          continue;
        }
        final var start = lineStarts.get(left.getLineNumber() - 1) + left.getColumnNumber() - 1;
        final var leftEnd = visitQuoteEnd(start, lineStarts.get(left.getLastLineNumber() - 1) + left.getLastColumnNumber() - 1);
        final var rightStart = lineStarts.get(right.getLineNumber() - 1) + right.getColumnNumber() - 1;
        final var end = visitQuoteEnd(rightStart, lineStarts.get(right.getLastLineNumber() - 1) + right.getLastColumnNumber() - 1);
        final var leftText = src.substring(start, leftEnd);
        final var rightText = src.substring(rightStart, end);
        if(!isBalanced(src.substring(start, end)) || !isBalanced(leftText) || !isBalanced(rightText)) {
          warnings.add("flow task '" + name + "': `" + src.substring(start, end) + "` has unbalanced parentheses, rewrite it by hand");
          continue;
        }
        final var negate = expression.getOperation().getText().equals("!=") ? "!" : "";
        replacements.add(new Replacement(start, end, negate + "Objects.equals(" + leftText.trim() + ", " + rightText.trim() + ")"));
      }
      replacements.sort((a, b) -> Integer.compare(b.start(), a.start()));
      final var result = new StringBuilder(src);
      var lastStart = Integer.MAX_VALUE;
      for(final var replacement : replacements) {
        if(replacement.end() > lastStart) {
          warnings.add("flow task '" + name + "': nested `==` in `" + src.substring(replacement.start(), replacement.end()) + "`, rewrite it by hand");
          continue;
        }
        result.replace(replacement.start(), replacement.end(), replacement.text());
        lastStart = replacement.start();
      }
      return result.toString();
    }

    // A string or char operand must end on its closing quote, whether or not the parser's end column includes it.
    private int visitQuoteEnd(int start, int end) {
      final var first = src.charAt(start);
      if(first != '"' && first != '\'') {
        return end;
      }
      var result = end;
      while(result <= start + 1 || src.charAt(result - 1) != first || src.charAt(result - 2) == '\\') {
        if(result >= src.length()) {
          return end;
        }
        result++;
      }
      return result;
    }

    private List<Integer> visitLineStarts() {
      final List<Integer> result = new ArrayList<>();
      result.add(0);
      for(int index = 0; index < src.length(); index++) {
        if(src.charAt(index) == '\n') {
          result.add(index + 1);
        }
      }
      return result;
    }

    private boolean isBalanced(String text) {
      var depth = 0;
      for(final var c : text.toCharArray()) {
        if(c == '(') {
          depth++;
        } else if(c == ')') {
          depth--;
        }
        if(depth < 0) {
          return false;
        }
      }
      return depth == 0;
    }
  }
}
