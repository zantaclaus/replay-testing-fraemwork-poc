package replay.config

import replay.model.ReplayError

// The -Preplay.<name>=<value> options of one command, as given on the command line.
final case class ReplayOptions(values: Map[String, String]) {

  def get(name: String): Option[String] = values.get(name).filter(_.nonEmpty)

  def flag(name: String): Boolean = get(name).contains("true")

  def require(name: String): Either[ReplayError, String] =
    get(name).toRight(ReplayError.Setup(s"missing option -Preplay.$name=..."))

  def settingOverrides: Map[String, String] = values.flatMap { case (name, value) =>
    ReplayOptions.settingPath(name).map(path => path -> value)
  }

  def asArguments: Vector[String] = values.toVector.sortBy(_._1).map { case (name, value) => s"--$name=$value" }

  def updated(name: String, value: String): ReplayOptions = copy(values = values.updated(name, value))

  // What the engineer asked for: the options without those that the Gradle tasks add. A session remembers these.
  def fromEngineer: Map[String, String] = values -- ReplayOptions.GradleStart

  // Gradle passes on output that is drawn in place only in its quiet mode with the plain console. A command that
  // was not started by a Gradle task has nothing in between.
  def drawsInPlace: Boolean =
    get(ReplayOptions.GradleConsole).forall(_.equalsIgnoreCase("plain")) &&
      get(ReplayOptions.GradleLogLevel).forall(_.equalsIgnoreCase("quiet"))

  // The command line that shows the live panel of the sessions of this agent, under the same data root.
  def watchCommand: String = {
    val task = get(ReplayOptions.GradleProject).fold("")(project => s"${project.stripSuffix(":")}:") + "replayWatch"
    val passedOn = Vector("agent", "dataRoot").flatMap(name => get(name).map(value => s"-Preplay.$name=$value"))
    (Vector("./gradlew", "-q", "--console=plain", task) ++ passedOn).mkString(" ")
  }
}

object ReplayOptions {
  // Not given by the engineer: the Gradle tasks add where and how Gradle was started.
  val GradleProject = "gradleProject"
  val GradleConsole = "gradleConsole"
  val GradleLogLevel = "gradleLogLevel"
  private val GradleStart = Set(GradleProject, GradleConsole, GradleLogLevel)

  // Options that steer a command. They are not settings.
  private val CommandOptions = Set(
    "agent",
    "from",
    "to",
    "days",
    "dryRun",
    "resume",
    "rerun",
    "hour",
    "runIds",
    "session",
    "step",
    "debug",
    "runsOf",
    "verdicts",
    "base",
    "head",
    "sessions",
    "store",
    "all",
    "batchSizes"
  ) ++ GradleStart

  // Short option names for the settings people change most.
  private val SettingAliases = Map(
    "warehouseQueries" -> "replay.warehouse.maxConcurrentQueries",
    "batchSize" -> "replay.sync.batchSize",
    "workers" -> "replay.workers",
    "runTimeLimitMs" -> "replay.runTimeLimitMs",
    "storeMaxGb" -> "replay.store.maxGb",
    "retain" -> "replay.store.retain",
    "dataRoot" -> "replay.dataRoot",
    "reportRoot" -> "replay.report.root",
    "sourceRoots" -> "replay.coverage.sourceRoots",
    "source" -> "replay.source.kind",
    "coverage" -> "replay.coverage.enabled",
    "progressSeconds" -> "replay.progress.intervalSeconds",
    "stalledAfterSeconds" -> "replay.progress.stalledAfterSeconds"
  )

  // S3: a login never comes from an option. Refuse anything that looks like one.
  private val SecretLike = "(?i).*(password|passwd|pwd|secret|token|credential|apikey|privatekey).*|(?i).*key$".r

  private val Argument = "--([A-Za-z0-9_.]+)=(.*)".r

  def parse(arguments: Seq[String]): Either[ReplayError, ReplayOptions] =
    arguments.foldLeft[Either[ReplayError, Map[String, String]]](Right(Map.empty)) { (parsed, argument) =>
      parsed.flatMap(values => parseOne(argument).map(values + _))
    }.map(ReplayOptions(_))

  private def parseOne(argument: String): Either[ReplayError, (String, String)] = argument match {
    case Argument(name, _) if SecretLike.matches(name) =>
      Left(
        ReplayError.Setup(s"option '$name' looks like a secret. The warehouse login comes from the environment only")
      )
    case Argument(name, value) if CommandOptions.contains(name) || settingPath(name).isDefined =>
      Right(name -> value)
    case Argument(name, _) =>
      Left(ReplayError.Setup(s"unknown option -Preplay.$name"))
    case other =>
      Left(ReplayError.Setup(s"cannot read argument '$other' (expected --name=value)"))
  }

  private def settingPath(name: String): Option[String] =
    SettingAliases.get(name).orElse(Some(s"replay.$name").filter(_ => name.contains(".")))
}
