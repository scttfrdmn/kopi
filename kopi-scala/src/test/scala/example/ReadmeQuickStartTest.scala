package example

import dev.burst.kopi.{KopiScala as Kopi, MapOptions, PartialResult}
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scala.concurrent.{ExecutionContext, Future}

/**
 * Compiles the README's Scala quick start from outside the kopi package, with
 * the Java API used in the same file. Nothing here calls AWS.
 */
class ReadmeQuickStartTest extends AnyFunSuite with Matchers:

  given ExecutionContext = ExecutionContext.global

  test("README Scala quick start compiles with the KopiScala import alias") {
    Kopi.register[Int, Int]("readme_double", x => Right(x * 2))
    Kopi.isWorker() shouldBe false

    val items = (0 until 100).toSeq
    // Type-checked, not run: running it would launch a session.
    val run: () => Future[Seq[Int]] =
      () => Kopi.map[Int, Int]("readme_double", items, MapOptions.defaults().workers(10))
    run should not be null
  }

  test("the Java Kopi class is usable from the same Scala file") {
    val tolerant: () => java.util.List[PartialResult[Integer]] =
      () => dev.burst.kopi.Kopi.mapTolerant("readme_double", java.util.List.of[Integer](1, 2), classOf[Integer])
    tolerant should not be null
  }
