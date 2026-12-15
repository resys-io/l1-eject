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

| Package | Contents |
|---|---|
| `<package>.dts` | one `<Name>Dt` per decision table |
| `<package>.flows` | one `<Name>Flow` per flow |
| `<package>.tasks` | one class per flow task, and `Services` |
| `<package>` | support: `Dt` (`qin` matching, value conversions), `Flows` (comparisons of mixed types), `Runtime`, `Log` |

- Decision table → `<Name>Dt`: `Input` / `Output` POJOs (Lombok `@Value @Builder`), rows as Java conditions in table
  order, one `execute(Input)`. Hit policy FIRST returns one `Output` (empty when nothing matches), ALL returns a list.
- Flow → `<Name>Flow`: one `execute(Input)` that calls one method per step in flow order; a switch is if / else if.
  A step method takes a small `Ctx` plus the POJOs it reads, logs what it accepted and returned in `Ctx`, and returns
  its result POJO; a returns step has its own POJO named after the step. `execute` returns `Result`:
  - `accepts`: the flow `Input`;
  - `returns`: the result of the last step that ran, typed as that step's result POJO (`Object`, with a warning,
    only when different paths end in steps returning different types);
  - `logs`: one field per step, a `Log<Accepts, Returns>` of its input POJO and result POJO (a list for a step that
    runs once per element of a list step; null for a step that didn't run).
- Flow task → its own Java source, `==` / `!=` rewritten to `Objects.equals`, `@ServiceData` removed; a nested class
  without Lombok accessors gets `@lombok.Data`, since flows use the beans through getters and setters. `Services`
  holds one instance of each. `Runtime` stands in for the engine type flow tasks take as a parameter.

## Known differences from the engine

- A failing step throws; the engine returns status ERROR.
- A missing value in a switch condition is null (the condition is false); the engine fails the run.
- Form steps need the Dialob runtime: they throw.
- A flow task that calls the engine `Runtime` doesn't compile against the stand-in: port it by hand.
