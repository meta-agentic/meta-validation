# meta-validation

[![CI](https://github.com/meta-agentic/meta-validation/actions/workflows/ci.yml/badge.svg)](https://github.com/meta-agentic/meta-validation/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/ai.meta-agentic/meta-validation?label=Maven%20Central)](https://central.sonatype.com/artifact/ai.meta-agentic/meta-validation)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-17%2B-orange.svg)](#requirements)

Annotate your Java types and get constructors that refuse invalid values.

You write the annotations. An annotation processor writes the checks into the constructor when you compile, as plain code with no reflection. There is no framework, no container and no runtime dependency beyond the annotations themselves.

> **Status:** pre-release. The first `0.x` version is being prepared. Until then, the API may change.

## Quick start

```java
import ai.metaagentic.validation.Min;
import ai.metaagentic.validation.NotBlank;

public record Book(@NotBlank String title, @Min(1) int copies) {
    public Book {} // required: this is where the checks are written
}
```

`new Book(" ", 1)` now throws `IllegalArgumentException: title must not be blank`.

Add the annotations to your project, and the processor to the compiler:

```xml
<dependency>
  <groupId>ai.meta-agentic</groupId>
  <artifactId>meta-validation</artifactId>
  <version>${meta-validation.version}</version>
</dependency>
```

```xml
<plugin>
  <groupId>org.apache.maven.plugins</groupId>
  <artifactId>maven-compiler-plugin</artifactId>
  <configuration>
    <annotationProcessorPaths>
      <path>
        <groupId>ai.meta-agentic</groupId>
        <artifactId>meta-validation-processor</artifactId>
        <version>${meta-validation.version}</version>
      </path>
    </annotationProcessorPaths>
    <fork>true</fork>
    <compilerArgs>
      <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED</arg>
      <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED</arg>
      <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.processing=ALL-UNNAMED</arg>
      <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED</arg>
      <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED</arg>
    </compilerArgs>
  </configuration>
</plugin>
```

Both parts are needed. With the annotations alone, your code compiles and nothing is checked. [samples/lending-library](samples/lending-library) is a complete project.

### Why the compiler flags

The processor changes javac's syntax tree, as Lombok does, and the JDK does not open those packages by default. `-J` passes a flag to the Java process that runs the compiler, so `<fork>true</fork>` has to be there too. Without the flags, the build stops with an `IllegalAccessError`.

To compile without a fork, put the same five flags in `.mvn/jvm.config`, one per line and without `-J`, and leave out `<fork>` and `<compilerArgs>`.

## Why not `jakarta.validation`

Because the two solve different problems.

`jakarta.validation` belongs **at the HTTP edge**. A framework collects the violations and turns them into a `400` with field paths, which is what an API caller needs. Keep using it for request objects.

meta-validation belongs **in the domain**. The checks run in the constructor, so an invalid instance cannot exist, whichever way it was created: an HTTP request, an import, a message consumer or a test. Checks at the edge miss all but the first.

## The annotations

| Annotation | On | Refuses |
|---|---|---|
| `@NotNull` | anything | `null` |
| `@NotBlank` | string | `null`, empty or only spaces |
| `@NotEmpty` | collection, map | `null` or no elements |
| `@Pattern("regex")` | string | a value the expression does not match in full |
| `@Length(max)` | string | too long, or shorter than `min` |
| `@Size(max)` | collection, map | too many elements, or fewer than `min` |
| `@NonNegative` | number | below zero |
| `@Min`, `@Max`, `@MinMax` | number | out of bounds; each bound can be exclusive |
| `@Before`, `@After` | `Instant` | on the wrong side of a fixed instant |
| `@FieldOrder(from, to)` | type | two fields in the wrong order |
| `@AssertTrue` | method of a class | the method returns `false` |

Only `@NotNull`, `@NotBlank` and `@NotEmpty` refuse `null`; the others let it pass, so combine them. A violated constraint throws `IllegalArgumentException`. For a check outside a constructor, call `Require` directly.

## Rules to know

**Records**

- A record with constraints needs a compact constructor, `public Book {}`. Without one the build fails and says so, because otherwise nothing would be checked.
- Other constructors of a record get no check of their own. They have to call the canonical one, which checks everything.
- `@AssertTrue` does not work on a record: its constructor checks run before the fields are set. Use `@FieldOrder` or `Require`.

**Classes**

- The checks run at the end of each constructor.
- A field is looked at only if it carries `@NotNull`, `@NotBlank`, `@NonNegative` or `@Pattern`. On a class, `@Min` alone has no effect; on a record component it does.

**When reflection is still used**

A few shapes cannot be decided at compile time. For these the constructor calls `Validated.check(...)`, which reads the annotations by reflection each time and gives the same results, only more slowly. The compiler prints a note with the type and the reason:

- an instance of a subclass of a class that is not final, and so every abstract class
- a class that inherits a constrained field or an `@AssertTrue` method
- a `@FieldOrder` on a class that names a static, inherited or unknown field
- a record whose only component is an array of references

## Requirements

- Java 17 or later. CI builds on 17 and 25.
- javac. Other compilers, such as Eclipse's, do not have the parts the processor uses.

## Building from source

```sh
mvn verify
```

## Contributing

Contributions are welcome. Please read [CONTRIBUTING.md](CONTRIBUTING.md). A pull request needs the contributor licence agreement in [CLA.md](CLA.md) signed once; a bot asks for it on your first pull request.

## Security

Please report a vulnerability privately, as the [meta-agentic security policy](https://github.com/meta-agentic/.github/blob/main/SECURITY.md) describes, and not in a public issue.

## Licence

[Apache License 2.0](LICENSE). See [NOTICE](NOTICE).
