# Installation

## Requirements

| Requirement | Version | Where it comes from |
|---|---|---|
| JDK | 17 or newer | `kopi-java/build.gradle` compiles with source and target 17 |
| Scala (kopi-scala only) | Scala 3 | `kopi-scala/build.gradle` builds against `scala3-library_3:3.4.2` |
| Gradle (to build kopi) | 8.8, through the included `./gradlew` | `gradle/wrapper/gradle-wrapper.properties`; CI builds with Temurin JDK 21 |
| burst-core CLI | see [burst-core installation](https://burst-core.dev/installation/) | provisions AWS and writes `~/.burst/config.json` |
| AWS resources | see [burst-core setup](https://burst-core.dev/setup/) | S3 bucket, IAM roles, ECS cluster |

!!! note
    Maven Central publishing is pending. The coordinates
    `dev.burstcore:kopi:0.2.0` and `dev.burstcore:kopi-scala:0.2.0` in the
    README do not resolve from Maven Central today, and the build has no
    `maven-publish` configuration, so `publishToMavenLocal` is not available
    either. Build the jars from source as shown below.

## Build the jars

```bash
git clone https://github.com/scttfrdmn/kopi.git
cd kopi
./gradlew jar
```

| Module | Jar | Coordinates used below |
|---|---|---|
| kopi-java | `kopi-java/build/libs/kopi-0.2.0.jar` | `dev.burstcore:kopi:0.2.0` |
| kopi-scala | `kopi-scala/build/libs/kopi-scala-0.2.0.jar` | `dev.burstcore:kopi-scala:0.2.0` |

The group (`dev.burstcore`), version (`0.2.0`) and artifact name (`kopi`) come
from `build.gradle` and `kopi-java/build.gradle`. A Scala project needs both
jars: kopi-scala calls into kopi-java.

## Dependencies kopi needs

The jars contain only kopi's own classes. Add these to your project as well;
they are the versions kopi's build declares.

| Dependency | Version | Scope |
|---|---|---|
| `software.amazon.awssdk:s3` | 2.26.27 | compile |
| `software.amazon.awssdk:ecs` | 2.26.27 | compile |
| `software.amazon.awssdk:ec2` | 2.26.27 | compile |
| `com.fasterxml.jackson.core:jackson-databind` | 2.17.2 | compile |
| `org.slf4j:slf4j-api` | 2.0.13 | compile |
| `ch.qos.logback:logback-classic` | 1.5.6 | runtime |

kopi's build pins the AWS SDK modules through `software.amazon.awssdk:bom:2.26.27`.

## Add kopi to a project

=== "Gradle (Kotlin DSL)"

    Copy the jars into a `libs/` directory in your project, then:

    ```kotlin
    dependencies {
        implementation(files("libs/kopi-0.2.0.jar"))
        // Scala projects use this line instead, kopi-scala first:
        // implementation(files("libs/kopi-scala-0.2.0.jar", "libs/kopi-0.2.0.jar"))

        implementation(platform("software.amazon.awssdk:bom:2.26.27"))
        implementation("software.amazon.awssdk:s3")
        implementation("software.amazon.awssdk:ecs")
        implementation("software.amazon.awssdk:ec2")
        implementation("com.fasterxml.jackson.core:jackson-databind:2.17.2")
        implementation("org.slf4j:slf4j-api:2.0.13")
        runtimeOnly("ch.qos.logback:logback-classic:1.5.6")
    }
    ```

=== "Maven"

    Install the jar into your local Maven repository (`~/.m2/repository`):

    ```bash
    mvn install:install-file -Dfile=kopi-java/build/libs/kopi-0.2.0.jar \
      -DgroupId=dev.burstcore -DartifactId=kopi -Dversion=0.2.0 -Dpackaging=jar
    ```

    Then in `pom.xml`:

    ```xml
    <dependencyManagement>
      <dependencies>
        <dependency>
          <groupId>software.amazon.awssdk</groupId>
          <artifactId>bom</artifactId>
          <version>2.26.27</version>
          <type>pom</type>
          <scope>import</scope>
        </dependency>
      </dependencies>
    </dependencyManagement>

    <dependencies>
      <dependency>
        <groupId>dev.burstcore</groupId>
        <artifactId>kopi</artifactId>
        <version>0.2.0</version>
      </dependency>
      <dependency>
        <groupId>software.amazon.awssdk</groupId>
        <artifactId>s3</artifactId>
      </dependency>
      <dependency>
        <groupId>software.amazon.awssdk</groupId>
        <artifactId>ecs</artifactId>
      </dependency>
      <dependency>
        <groupId>software.amazon.awssdk</groupId>
        <artifactId>ec2</artifactId>
      </dependency>
      <dependency>
        <groupId>com.fasterxml.jackson.core</groupId>
        <artifactId>jackson-databind</artifactId>
        <version>2.17.2</version>
      </dependency>
      <dependency>
        <groupId>org.slf4j</groupId>
        <artifactId>slf4j-api</artifactId>
        <version>2.0.13</version>
      </dependency>
      <dependency>
        <groupId>ch.qos.logback</groupId>
        <artifactId>logback-classic</artifactId>
        <version>1.5.6</version>
        <scope>runtime</scope>
      </dependency>
    </dependencies>
    ```

    `install:install-file` writes a POM with no dependencies, which is why the
    list above names them.

=== "sbt"

    Install both jars into your local Maven repository:

    ```bash
    mvn install:install-file -Dfile=kopi-scala/build/libs/kopi-scala-0.2.0.jar \
      -DgroupId=dev.burstcore -DartifactId=kopi-scala -Dversion=0.2.0 -Dpackaging=jar
    mvn install:install-file -Dfile=kopi-java/build/libs/kopi-0.2.0.jar \
      -DgroupId=dev.burstcore -DartifactId=kopi -Dversion=0.2.0 -Dpackaging=jar
    ```

    Then in `build.sbt`, with `kopi-scala` listed before `kopi`:

    ```scala
    resolvers += Resolver.mavenLocal

    libraryDependencies ++= Seq(
      "dev.burstcore" % "kopi-scala" % "0.2.0",
      "dev.burstcore" % "kopi" % "0.2.0",
      "software.amazon.awssdk" % "s3" % "2.26.27",
      "software.amazon.awssdk" % "ecs" % "2.26.27",
      "software.amazon.awssdk" % "ec2" % "2.26.27",
      "com.fasterxml.jackson.core" % "jackson-databind" % "2.17.2",
      "org.slf4j" % "slf4j-api" % "2.0.13",
      "ch.qos.logback" % "logback-classic" % "1.5.6" % Runtime
    )
    ```

    The jars are plain Java-style artifacts, so they use `%`, not `%%`.

!!! warning "Classpath order for Scala"
    Both jars contain a class file named `dev/burst/kopi/Kopi.class`: kopi-java's
    `Kopi` class, and the static forwarder for kopi-scala's `Kopi` object. The
    compiler and the JVM use whichever comes first on the classpath. With
    kopi-java first, Scala code that calls `Kopi.register[Int, Int](...)` does
    not compile, because `Kopi` resolves to the Java class. Put kopi-scala first,
    as in the Gradle and sbt snippets above. In that order the Java `Kopi`
    class is hidden, so Java-only methods such as `Kopi.mapTolerant` are not
    reachable from the same project. Putting both jars' contents into one fat
    jar has the same problem: only one `Kopi.class` survives.

## Before the first `map` call

- **burst-core CLI and AWS setup.** Install the CLI
  ([installation](https://burst-core.dev/installation/)) and run
  `burst-core setup` ([setup](https://burst-core.dev/setup/)). kopi reads
  `~/.burst/config.json`, or the file named by `BURST_CONFIG_PATH`. If the file
  is missing, `map` throws a `KopiException` whose message includes
  ``burst config not found at <path> — run `burst-core setup` to create it``.
- **AWS credentials.** kopi builds its S3, ECS and EC2 clients with a region
  and no explicit credentials, so the AWS SDK for Java v2 default credentials
  chain applies (environment variables, `~/.aws` profiles, and so on).
- **A worker image.** Every session launches
  `{ecr_base_uri}/kopi-workers:latest`. kopi does not build or push this image,
  and the repo has no Dockerfile. See
  [Architecture: worker image](architecture.md#worker-image) for what the image
  must contain.
- **A default VPC.** Workers run in the region's default VPC. Without one,
  `map` fails with ``no default VPC found in region — run `aws ec2 create-default-vpc` ``.
