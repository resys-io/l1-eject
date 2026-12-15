# l1-eject

Converts limaone assets — flows, decision tables, flow tasks — into plain Java that needs only the JDK and Lombok.

## Run

```
mvn compile exec:java -Dexec.args="<assetFolder> [outFolder] [package]"
```

Example on the bundled samples:

```
mvn compile exec:java -Dexec.args="samples target/java-export-out generated.assets"
```

Or run `io.resys.l1eject.JavaExportMain` from the IDE with the same arguments.

Output: Java sources in `<outFolder>/src`, compiled once into `<outFolder>/classes` as a check. The run exits with 1
and prints javac's errors when the generated code doesn't compile. `WARN not translated: …` lines list what needs
porting by hand.

## Setup

- Java 25, Maven.
- `limaone.version` in `pom.xml`: the limaone-compiler release available in your Maven repository.

## Asset folder

Read recursively:

| File | Read as |
|---|---|
| `*.txt`, `*.java` | flow task source |
| `*.json` | decision table, the composer's JSON command array |
| `*.yaml`, `*.yml` with a line starting `hitPolicy:` or `table:` | decision table, YAML table syntax |
| other `*.yaml`, `*.yml` | flow |

Everything is compiled as one world, so flows find their decision tables and flow tasks by name.

## What comes out

- Decision table → `<Name>Dt`: `Input` / `Output` POJOs (Lombok `@Value @Builder`), rows as Java conditions in table
  order, one `execute(Input)`. Hit policy FIRST returns one `Output` (empty when nothing matches), ALL returns a list.
- Flow → `<Name>Flow`: `Input` / `Output` POJOs, one `execute(Input)` that calls one method per step in flow order;
  a switch is if / else if. A step method takes the POJOs it reads and returns its result POJO.
- Flow task → its own Java source, `==` / `!=` rewritten to `Objects.equals`; `Services` holds one instance of each.
- Support next to them: `Dt` (`qin` matching, value conversions), `Flows` (comparisons of mixed types),
  `Runtime` / `ServiceData` stand-ins for the engine types flow tasks reference.

## Known differences from the engine

- A failing step throws; the engine returns status ERROR.
- A flow that ends without reaching a returns step returns null; a flow without any returns step is `void`.
- A missing value in a switch condition is null (the condition is false); the engine fails the run.
- Form steps need the Dialob runtime: they throw.
- A flow task that calls the engine `Runtime` doesn't compile against the stand-in: port it by hand.
