package dev.burst.kopi

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import java.io.File
import java.net.{JarURLConnection, URL}
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/**
 * kopi-java and kopi-scala must not contain class files with the same name:
 * whichever jar comes first on a classpath (or survives in a fat jar) would
 * hide the other's class.
 */
class ClassNameClashTest extends AnyFunSuite with Matchers:

  private val pkgDir = "dev/burst/kopi/"

  /** Class files under dev/burst/kopi/ in each classpath root, by root. */
  private def classFilesByRoot: Map[String, Set[String]] =
    getClass.getClassLoader.getResources(pkgDir).asScala.toList.map { url =>
      url.getProtocol match
        case "jar" =>
          val conn = url.openConnection().asInstanceOf[JarURLConnection]
          conn.setUseCaches(false)
          val jar = conn.getJarFile
          try
            val names = jar.entries().asScala.map(_.getName)
              .filter(n => n.startsWith(pkgDir) && n.endsWith(".class")).toSet
            conn.getJarFileURL.toString -> names
          finally jar.close()
        case "file" =>
          val dir = Paths.get(url.toURI)
          val root = dir.getParent.getParent.getParent // strip dev/burst/kopi
          val names = Files.walk(dir).iterator().asScala
            .filter(p => p.toString.endsWith(".class"))
            .map(p => root.relativize(p).toString.replace(File.separatorChar, '/'))
            .toSet
          root.toString -> names
        case other => fail(s"unexpected classpath URL $url ($other)")
    }.toMap

  test("kopi-java and kopi-scala share no class file names") {
    // Leave out this module's test classes; only the two libraries matter.
    val testRoot = Paths.get(getClass.getProtectionDomain.getCodeSource.getLocation.toURI).toString
    val roots = classFilesByRoot.filter((root, _) => root != testRoot)
    roots.size shouldBe 2

    val shared = roots.values.reduce(_ intersect _)
    withClue(s"class files in both ${roots.keys.mkString(" and ")}: ") {
      shared shouldBe empty
    }
  }

  test("Java Kopi.mapTolerant is reachable with kopi-scala first on the classpath") {
    // Gradle puts this module's classes ahead of kopi-java on the test classpath.
    val kopi = Class.forName("dev.burst.kopi.Kopi")
    kopi.getMethods.map(_.getName) should contain allOf ("map", "mapTolerant", "register")
  }
