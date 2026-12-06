# kopi

Cloud bursting for Java and Scala: a parallel map whose work runs on AWS Fargate.

kopi takes a list of items and a function you registered by name, splits the
list into chunks, and runs each chunk in its own ECS Fargate task. Results come
back in input order. Use it where a local program would call
`items.parallelStream().map(fn).toList()` and the work outgrows one machine. The
application jar you build is also the worker: when it starts inside a Fargate
task, it runs the registered function instead of your normal `main` code.

There are two modules:

| Module | Language | API |
|---|---|---|
| kopi (`kopi-java/`) | Java 17 | `Kopi.map` returns a `List`; `Kopi.mapTolerant` returns one `PartialResult` per item |
| kopi-scala (`kopi-scala/`) | Scala 3 | `Kopi.map` returns a `Future[Seq[U]]` |

## Install

kopi is not on Maven Central yet. Build the jars from source:

```bash
git clone https://github.com/scttfrdmn/kopi.git
cd kopi
./gradlew jar
```

This writes `kopi-java/build/libs/kopi-0.2.0.jar` and
`kopi-scala/build/libs/kopi-scala-0.2.0.jar`. The jars do not bundle their
dependencies. [Installation](installation.md) shows how to add them, with the
dependencies they need, to a Gradle, Maven or sbt project.

## Quick example

```java
import dev.burst.kopi.Kopi;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public class DoubleApp {
    public static void main(String[] args) throws Exception {
        // Register before the worker check
        Kopi.register("double", Integer.class, Integer.class, x -> x * 2);

        if (Kopi.isWorker()) {
            System.exit(Kopi.runWorker());
        }

        List<Integer> items = IntStream.range(0, 100).boxed().collect(Collectors.toList());
        List<Integer> results = Kopi.map("double", items, Integer.class);
        System.out.println("got " + results.size() + " results");
    }
}
```

The [Quickstart](quickstart.md) covers options, failures, cost and the Scala
version.

## How it fits

kopi is the Java and Scala client of [burst-core](https://burst-core.dev/). The
`burst-core` CLI provisions the shared AWS resources (S3 bucket, IAM roles, ECS
cluster) once and writes `~/.burst/config.json`; kopi reads that file, writes
task files to S3, and launches workers as ECS Fargate tasks in your own AWS
account. The S3 layout and session manifest follow the burst-core contract;
[Architecture](architecture.md) lists where kopi differs from it.

Part of the [burst family](https://burst-core.dev/).
