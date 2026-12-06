# Scala API

`object Kopi` in package `dev.burst.kopi`, in the kopi-scala jar
(`kopi-scala/`, Scala 3). It is a thin wrapper over the Java module: it uses the
Java `MapOptions`, `KopiException` and `PartialException`, and runs sessions
through the same Java code. Signatures below are copied from the source.

kopi-scala needs the kopi jar on the classpath after it; see
[Installation](installation.md#add-kopi-to-a-project) for why the order matters.

## `Kopi.register[T: ClassTag, U: ClassTag](name: String, fn: T => Either[String, U]): Unit`

```scala
def register[T: ClassTag, U: ClassTag](
  name: String,
  fn: T => Either[String, U]
): Unit
```

Registers `fn` under `name` for worker dispatch. Call it before the
`isWorker()` check.

| Parameter | Type | Meaning |
|---|---|---|
| `name` | `String` | Name passed to `map` |
| `fn` | `T => Either[String, U]` | `Right(result)` for success, `Left(message)` to fail the item |
| `T`, `U` | type parameters with `ClassTag` | Their runtime classes are what Jackson converts items and results to |

A `Left(message)` becomes that item's error message. As on the Java side, an
empty or blank message is not recorded as an error, so `Left("")` counts as a
success. Its value is JSON `null` converted to `U`, which is `0` for `Int`.

## `Kopi.isWorker(): Boolean`

```scala
def isWorker(): Boolean
```

Returns `true` when `BURST_WORKER=1` is set, as it is inside a kopi worker.

## `Kopi.runWorker(): Int`

```scala
def runWorker(): Int
```

Runs the worker lifecycle and returns `0` on success or `1` on error. Pass the
result to `System.exit`.

## `Kopi.map[T: ClassTag, U: ClassTag](fnName: String, items: Seq[T], opts: MapOptions = MapOptions.defaults())(using ec: ExecutionContext): Future[Seq[U]]`

```scala
def map[T: ClassTag, U: ClassTag](
  fnName: String,
  items: Seq[T],
  opts: MapOptions = MapOptions.defaults()
)(using ec: ExecutionContext): Future[Seq[U]]
```

Runs the function registered as `fnName` on every item across Fargate workers.

| Parameter | Type | Default | Meaning |
|---|---|---|---|
| `fnName` | `String` | | Name used in `register` |
| `items` | `Seq[T]` | | Inputs; each is converted to JSON with Jackson |
| `opts` | `MapOptions` | `MapOptions.defaults()` | The Java options builder; see [`MapOptions`](api-java.md#mapoptions) |
| `ec` | `ExecutionContext` | (using) | Runs the session |

Returns a `Future[Seq[U]]` with results in input order. The whole session,
including the 2-second polling loop, runs as one blocking task on `ec`, so it
occupies one of its threads until the session ends.

The future fails with a `KopiException`:

- `KopiException`s from the session pass through unchanged (cost limit, S3, ECS,
  timeout; the messages are listed in the
  [Java reference](api-java.md#kopiexception)).
- Any other exception is wrapped in a `KopiException` with the same message.
  A missing config file, for example, fails the future with
  ``burst config not found at <path> — run `burst-core setup` to create it``,
  without the `failed to load burst config:` prefix the Java `map` adds.
- Item failures are meant to fail it with `PartialException`, but in 0.2.0
  they produce a `KopiException` with the message `session failed: null`; see
  the [warning in the Java reference](api-java.md#partialexception).

## What the Scala object does not have

- **No `mapTolerant`.** The object exposes `register`, `isWorker`, `runWorker`
  and `map` only. With kopi-scala ahead of kopi on the classpath, the Java
  `Kopi.mapTolerant` is hidden as well.
- **No Scala JSON support.** Items and results go through a plain Jackson
  `ObjectMapper` with no Scala module registered. The README and tests use
  `Int` and `String`; check that your own types round-trip through a default
  `ObjectMapper` before relying on them.

## Example

```scala
import dev.burst.kopi.{Kopi, KopiException, MapOptions}
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration.*

given ExecutionContext = ExecutionContext.global

@main def halves(): Unit =
  Kopi.register[Int, Int]("half", x =>
    if x % 2 == 0 then Right(x / 2) else Left(s"odd: $x"))

  if Kopi.isWorker() then
    System.exit(Kopi.runWorker())

  val items = (0 until 100).toSeq
  try
    val results = Await.result(
      Kopi.map[Int, Int]("half", items, MapOptions.defaults().workers(4).timeout(900)),
      30.minutes)
    println(results.sum)
  catch
    case e: KopiException => println(s"kopi: ${e.getMessage}")
```
