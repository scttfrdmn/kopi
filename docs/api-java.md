# Java API

Package `dev.burst.kopi`, in the kopi jar (`kopi-java/`). Everything a program
calls is on the `Kopi` class, configured with `MapOptions`. Signatures below are
copied from the source.

## `Kopi.register(String name, Class<T> inputType, Class<U> outputType, ThrowingFunction<T, U> fn)`

```java
public static <T, U> void register(
        String name,
        Class<T> inputType,
        Class<U> outputType,
        ThrowingFunction<T, U> fn)
```

Registers `fn` under `name` so a worker can dispatch to it. Call it before the
`isWorker()` check, because the worker runs the same `main`. Registering the
same name again replaces the earlier function.

| Parameter | Type | Meaning |
|---|---|---|
| `name` | `String` | Name passed to `map` / `mapTolerant` |
| `inputType` | `Class<T>` | Class each JSON item is converted to on the worker |
| `outputType` | `Class<U>` | Class of the function's result |
| `fn` | `ThrowingFunction<T, U>` | The function; may throw any `Exception` |

Returns nothing. An exception thrown by `fn` fails only the item it was called
on; its message becomes that item's error.

## `Kopi.isWorker()`

```java
public static boolean isWorker()
```

Returns `true` when the environment variable `BURST_WORKER` is exactly `1`.
kopi sets it in every worker's task definition.

## `Kopi.runWorker()`

```java
public static int runWorker() throws Exception
```

Runs one worker: reads its task from S3, calls the registered function on each
item, writes the result and status back. Returns `0` when the task completed
(even if some items failed) and `1` on an error such as a missing `BURST_*`
environment variable or an S3 failure. Pass the return value to
`System.exit`. It is declared `throws Exception`, but the implementation catches
and logs any `Exception` and returns `1` instead.

## `Kopi.map(String fnName, List<T> items, Class<U> resultType, MapOptions opts)`

```java
public static <T, U> List<U> map(
        String fnName,
        List<T> items,
        Class<U> resultType,
        MapOptions opts) throws KopiException
```

Runs the function registered as `fnName` on every item across Fargate workers
and blocks until all tasks finish.

| Parameter | Type | Meaning |
|---|---|---|
| `fnName` | `String` | Name used in `register` |
| `items` | `List<T>` | Inputs; each is converted to JSON with Jackson |
| `resultType` | `Class<U>` | Class each JSON result is converted back to |
| `opts` | `MapOptions` | Options; unset fields fall back to the config file |

Returns the results as a `List<U>` in input order.

Throws `KopiException` for a missing or unreadable config, a cost estimate over
`maxCost`, S3 or ECS errors, a timeout, or a result that cannot be converted to
`resultType`. It is documented to throw `PartialException` when some items
fail, but in 0.2.0 that path throws a plain `KopiException` instead; see
[`PartialException`](#partialexception).

`resultType` is a `Class`, so a generic result such as `List<Item>` comes back
as Jackson's default for the raw class.

## `Kopi.map(String fnName, List<T> items, Class<U> resultType)`

```java
public static <T, U> List<U> map(
        String fnName,
        List<T> items,
        Class<U> resultType) throws KopiException
```

Same as the four-argument `map` with `MapOptions.defaults()`.

## `Kopi.mapTolerant(String fnName, List<T> items, Class<U> resultType, MapOptions opts)`

```java
public static <T, U> List<PartialResult<U>> mapTolerant(
        String fnName,
        List<T> items,
        Class<U> resultType,
        MapOptions opts) throws KopiException
```

Like `map`, but returns one [`PartialResult<U>`](#partialresultu) per input
item, in input order, and does not throw for item failures. A result that
cannot be converted to `resultType` becomes a failure with the error
`deserialization error: <message>`.

Throws `KopiException` for infrastructure failures only: config, cost limit,
S3, ECS, timeout. A task whose worker failed without writing a result file
(status `failed`) makes the whole call throw, because kopi cannot download
that task's results.

## `Kopi.mapTolerant(String fnName, List<T> items, Class<U> resultType)`

```java
public static <T, U> List<PartialResult<U>> mapTolerant(
        String fnName,
        List<T> items,
        Class<U> resultType) throws KopiException
```

Same as the four-argument `mapTolerant` with `MapOptions.defaults()`.

## `MapOptions`

```java
public class MapOptions
```

A mutable builder. Create one with `MapOptions.defaults()`, which leaves every
field unset; each setter returns the same instance.

### `MapOptions.defaults()`

```java
public static MapOptions defaults()
```

Returns a new `MapOptions` with all fields unset, so every value comes from
`~/.burst/config.json` or kopi's built-in defaults.

### Setters

| Method | Type | Default when unset | Meaning |
|---|---|---|---|
| `workers(int n)` | `int` | config `default_workers` (10) | Requested workers. kopi makes `min(n, items.size())` chunks, one Fargate task each |
| `cpu(int cpu)` | `int` | config `default_cpu` (2) | vCPUs per task; the task definition gets `cpu × 1024` CPU units. Whole numbers only |
| `memoryGb(int gb)` | `int` | config `default_memory_gb` (4) | Memory per task; the task definition gets `gb × 1024` MiB |
| `backend(String backend)` | `String` | config `backend` (`"fargate"`) | Recorded in the session manifest only. Tasks always launch on Fargate |
| `spot(boolean spot)` | `boolean` | `false` | Launch on the `FARGATE_SPOT` capacity provider. Spot is used if this **or** config `spot` is `true`, so `spot(false)` cannot turn off a config `"spot": true` |
| `maxCost(double usd)` | `double` | config `max_cost_per_job` (0 = no limit) | Ceiling in USD per hour, checked against kopi's estimate before launch |
| `timeout(int seconds)` | `int` | `0` (wait indefinitely) | How long to wait for results. Not read from the config file |
| `region(String region)` | `String` | config `region` (`"us-west-2"`) | Region for kopi's S3, ECS and EC2 clients, passed to workers as `BURST_REGION` |
| `arch(String arch)` | `String` | `"amd64"` | `"arm64"` registers the task definition for ARM64 (Graviton); any other value means X86_64 |

The defaults in parentheses are the values kopi uses when the config file
omits the key. A numeric option counts as unset when it is `0` or less; a
string option when it is `null` or blank.

### Getters

`getWorkers()`, `getCpu()`, `getMemoryGb()`, `getBackend()`, `isSpot()`,
`getMaxCost()`, `getTimeoutSeconds()`, `getRegion()`, `getArch()` return the
values as set, before any fallback to the config file.

## `PartialResult<U>`

```java
public record PartialResult<U>(U value, String error)
```

One item's outcome from `mapTolerant`. On success `value()` holds the result
and `error()` is `null`; on failure `value()` is `null` and `error()` holds the
message.

| Member | Returns | Meaning |
|---|---|---|
| `value()` | `U` | The result, or `null` for a failed item |
| `error()` | `String` | The error message, or `null` for a successful item |
| `isSuccess()` | `boolean` | `true` when `error()` is `null` |
| `PartialResult.success(U value)` | `PartialResult<U>` | Factory for a success |
| `PartialResult.failure(String error)` | `PartialResult<U>` | Factory for a failure |

The worker records an item as failed only when the exception message is
non-blank. An exception with a `null` or blank message produces a success
whose value is JSON `null` converted to `U`: `null` for a reference type such
as `Integer`, `0` for `int.class`.

## `ThrowingFunction<T, U>`

```java
@FunctionalInterface
public interface ThrowingFunction<T, U> {
    U apply(T input) throws Exception;
}
```

The function type `register` accepts. A lambda passed to `register` may throw
checked exceptions.

## `KopiException`

```java
public class KopiException extends Exception
```

The base exception for kopi errors. It is a checked exception.

| Constructor | Meaning |
|---|---|
| `KopiException(String message)` | Error with a message |
| `KopiException(String message, Throwable cause)` | Error wrapping a cause |

Messages `map` and `mapTolerant` produce, from the source:

| Message starts with | Cause |
|---|---|
| `failed to load burst config:` | Config file missing, unreadable, or not parseable (including unknown keys) |
| `estimated cost` … `exceeds limit` | Cost estimate above `maxCost` / `max_cost_per_job`; nothing was launched |
| `S3 upload failed:` | Writing task files failed |
| `failed to write manifest:` | Writing `manifest.json` failed |
| `failed to register ECS task definition:` | `RegisterTaskDefinition` failed |
| `no default VPC found in region` | The region has no default VPC |
| `no subnets found in default VPC` | The default VPC has no subnets |
| `no default security group found` | No security group named `default` |
| `RunTask failed for task-NNNN:` | The `RunTask` call failed |
| `ECS task failure for task-NNNN:` | `RunTask` returned a failure (reason and detail follow) |
| `timeout waiting for session` | `timeout` elapsed before all tasks reported |
| `result download failed:` | A task's `.result` file could not be read |
| `failed to deserialize result:` | A result did not convert to `resultType` (`map` only) |
| `session failed:` / `tolerant session failed:` | Any other exception, wrapped |

## `PartialException`

```java
public class PartialException extends KopiException
```

Meant to signal that a `map` completed with some failed items. Its message is
`burst map partially failed: <succeeded> succeeded, <failed> failed`.

| Member | Returns | Meaning |
|---|---|---|
| `PartialException(List<Object> results, List<String> errors, int failed, int succeeded)` | | Constructor |
| `getResults()` | `List<Object>` | Results in input order; `null` for failed items |
| `getErrors()` | `List<String>` | Error messages in input order; `null` for successful items |
| `getFailed()` | `int` | Number of failed items |
| `getSucceeded()` | `int` | Number of successful items |

!!! warning
    In 0.2.0 the constructor stores its lists with `List.copyOf`, which throws
    `NullPointerException` on `null` elements. Every partial failure has
    `null` entries, so `map` never throws `PartialException`: you get a
    `KopiException` with the message `session failed: null` and a
    `NullPointerException` cause. Use `mapTolerant` for per-item errors.

## Error types compared with burst-core

burst-core's [contract](https://burst-core.dev/burst-core/architecture/)
defines five error types. kopi has two exception classes; the rest are plain
`KopiException` messages.

| burst-core | kopi |
|---|---|
| `BurstPartialError` | `PartialException` (`getResults`, `getErrors`, `getFailed`, `getSucceeded`); not raised in 0.2.0, see above |
| `BurstCostLimitError` | `KopiException`: `estimated cost X $/hr exceeds limit Y $/hr`, raised before launch, no structured fields |
| `BurstTimeoutError` | `KopiException`: `timeout waiting for session <id>` |
| `BurstQuotaError` | No equivalent. Launch failures surface as `RunTask failed …` or `ECS task failure …` |
| `BurstSetupError` | No equivalent. A missing config surfaces as `failed to load burst config: …` |

## Other public classes

These classes are public because the Scala module and the tests call them.
Applications normally do not.

| Class | Role |
|---|---|
| `dev.burst.kopi.config.Config` | Loads `~/.burst/config.json`; see [Architecture](architecture.md#configuration) |
| `dev.burst.kopi.session.Session` | Runs a session: upload, launch, poll, download |
| `dev.burst.kopi.session.SessionId` | Generates session IDs |
| `dev.burst.kopi.worker.Worker` | Worker-side lifecycle behind `isWorker` / `runWorker` |
| `dev.burst.kopi.registry.FunctionRegistry` | Name-to-function map behind `register` |
| `dev.burst.kopi.serialize.TaskPayload`, `ResultPayload` | JSON shapes of `.task` and `.result` files |
