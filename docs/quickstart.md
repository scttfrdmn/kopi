# Quickstart

This walk-through assumes kopi is on your classpath ([Installation](installation.md)),
`burst-core setup` has written `~/.burst/config.json`, and a worker image exists
(see [step 5](#5-package-the-worker-image)).

## 1. Register a function

Every function a worker can run is registered under a name, with the input and
output classes kopi uses to convert items to and from JSON.

```java
record Item(int value) {}
record Result(int doubled) {}

Kopi.register("process", Item.class, Result.class,
        item -> new Result(item.value() * 2));
```

The function is a `ThrowingFunction<T, U>`, so it may throw checked
exceptions. Inputs and results travel as JSON through a default Jackson
`ObjectMapper`: records (as here), boxed primitives such as `Integer`, and
`String` work, as does any type a default `ObjectMapper` can write and read back.

## 2. Add the worker check

The jar that runs your program is also the worker. Inside a Fargate task kopi
sets `BURST_WORKER=1`, and `Kopi.isWorker()` returns `true`. Register functions
first, then check, then run your normal code:

```java
import dev.burst.kopi.Kopi;
import dev.burst.kopi.MapOptions;
import java.util.List;
import java.util.stream.IntStream;

public class MyApp {
    record Item(int value) {}
    record Result(int doubled) {}

    public static void main(String[] args) throws Exception {
        // 1. Register functions: the worker runs this same main()
        Kopi.register("process", Item.class, Result.class,
                item -> new Result(item.value() * 2));

        // 2. Worker check, near the top of main()
        if (Kopi.isWorker()) {
            System.exit(Kopi.runWorker());
        }

        // 3. Normal application code
        List<Item> items = IntStream.range(0, 100)
                .mapToObj(Item::new)
                .toList();

        List<Result> results = Kopi.map("process", items, Result.class,
                MapOptions.defaults().workers(10).spot(true));

        System.out.printf("Got %d results%n", results.size());
    }
}
```

A function registered after the worker check never exists on the worker; each
item then fails with
``function "process" not registered — call Kopi.register() before map()``.

## 3. Map and read results

`Kopi.map` blocks until every task has finished, then returns the results in
the same order as `items`. kopi splits the list into
`min(workers, items.size())` chunks and runs one Fargate task per chunk.
Options left unset fall back to `~/.burst/config.json`:

```java
MapOptions opts = MapOptions.defaults()
        .workers(20)      // number of chunks / Fargate tasks
        .cpu(2)           // vCPUs per task
        .memoryGb(4)      // GB per task
        .spot(true)       // Fargate Spot
        .timeout(1800)    // stop waiting after 30 minutes
        .arch("arm64");   // Graviton workers; the image must be arm64
```

The full list, with how each option falls back to the config file, is in the
[Java API reference](api-java.md#mapoptions).

!!! warning "Set a timeout"
    kopi waits by polling each task's status file in S3 every 2 seconds. A
    worker that dies before writing a status (for example, the image fails to
    start) never reports one, and with the default `timeout(0)` `map` waits
    indefinitely. On timeout `map` throws `KopiException`
    (`timeout waiting for session <id>`); kopi does not stop the ECS tasks.

## 4. Handle failures

An exception thrown by your function fails that item only. The worker records
the exception message and moves on to the next item in its chunk.

```java
Kopi.register("half", Integer.class, Integer.class, x -> {
    if (x % 2 != 0) {
        throw new IllegalArgumentException("odd: " + x);
    }
    return x / 2;
});
```

### Per-item results with `mapTolerant`

`Kopi.mapTolerant` returns one `PartialResult` per input item and does not
throw for item failures. It still throws `KopiException` for infrastructure
failures (config, S3, ECS, timeout).

```java
List<PartialResult<Integer>> out = Kopi.mapTolerant("half", items, Integer.class,
        MapOptions.defaults().workers(4).timeout(900));

for (int i = 0; i < out.size(); i++) {
    PartialResult<Integer> r = out.get(i);
    if (r.isSuccess()) {
        System.out.println(items.get(i) + " -> " + r.value());
    } else {
        System.err.println(items.get(i) + " failed: " + r.error());
    }
}
```

### `PartialException` from `map`

`Kopi.map` is declared to throw `PartialException` when some items fail, with
the partial results and error messages attached:

```java
try {
    List<Integer> halves = Kopi.map("half", items, Integer.class);
} catch (PartialException e) {
    System.err.printf("%d failed, %d succeeded%n", e.getFailed(), e.getSucceeded());
    List<Object> values = e.getResults();   // null where an item failed
    List<String> errors = e.getErrors();    // null where an item succeeded
} catch (KopiException e) {
    System.err.println(e.getMessage());
}
```

!!! warning "`PartialException` is not raised in 0.2.0"
    The `PartialException` constructor copies its lists with `List.copyOf`,
    which rejects `null` elements, and the lists always contain `null` at
    failed (results) or successful (errors) positions. Constructing it throws
    `NullPointerException`, so an item failure in `map` reaches you as a plain
    `KopiException` with the message `session failed: null` and a
    `NullPointerException` cause. kopi logs the counts first
    (`kopi partial failure: <n> succeeded, <m> failed`). Use `mapTolerant` when
    you need per-item errors.

An exception whose message is `null` or blank (for example `new RuntimeException()`)
is not recorded as an error: the item comes back as a success with a `null`
value. Throw exceptions with a message.

## 5. Package the worker image

Each session launches the image `{ecr_base_uri}/kopi-workers:latest`, where
`ecr_base_uri` comes from `~/.burst/config.json`. kopi does not build or push
it. The image needs:

- your application and all of its dependencies, including kopi and the
  libraries listed in [Installation](installation.md#dependencies-kopi-needs);
- a default command that starts the same `main` you run locally (the task
  definition sets no command, only environment variables);
- the CPU architecture you pass to `arch` (`amd64` unless you set `arm64`).

The ECS task role from the config needs read and write access to the S3
bucket. Details are in [Architecture](architecture.md#worker-image).

## 6. Cost

kopi does not print a cost summary. Before it uploads anything, it estimates
an hourly cost from the requested worker count:

```
workers × (cpu × $0.04048 + memoryGb × $0.004445) per hour
```

The source describes these as rough us-west-2 on-demand Fargate rates; the
estimate does not change for Spot, region or architecture. With the defaults
(10 workers, 2 vCPU, 4 GB) it is $0.9874/hr. If `maxCost` (or the config's
`max_cost_per_job`) is above zero and the estimate exceeds it, `map` throws
before launching anything:

```java
try {
    Kopi.map("process", items, Result.class, MapOptions.defaults().maxCost(0.50));
} catch (KopiException e) {
    System.err.println(e.getMessage());
    // estimated cost 0.9874 $/hr exceeds limit 0.5000 $/hr
}
```

The estimate is also written to the session manifest as
`cost_estimate_per_hour`.

## Progress output

kopi logs through SLF4J. At INFO it reports the session start
(`kopi session starting: session=jv-20261206-1a2b3c4d fn=process items=100`),
the chunk count, uploads, launch, and completion; per-poll progress is at DEBUG.
The kopi jar includes a `logback.xml` that sends INFO to the console.

## Scala

The Scala module wraps the same machinery and returns a `Future`. Functions
return `Either[String, U]`: `Right` is a result, `Left` is that item's error
message.

```scala
import dev.burst.kopi.{Kopi, MapOptions}
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration.*

given ExecutionContext = ExecutionContext.global

@main def run(): Unit =
  // 1. Register your function
  Kopi.register[Int, Int]("double", x => Right(x * 2))

  // 2. Worker check
  if Kopi.isWorker() then
    System.exit(Kopi.runWorker())

  // 3. Distribute work
  val items = (0 until 100).toSeq
  val future = Kopi.map[Int, Int]("double", items,
    MapOptions.defaults().workers(10))

  val results = Await.result(future, 5.minutes)
  println(s"Got ${results.size} results")
```

Failures arrive as a failed `Future` holding a `KopiException`. The Scala
object has no `mapTolerant`. See the [Scala API reference](api-scala.md).
