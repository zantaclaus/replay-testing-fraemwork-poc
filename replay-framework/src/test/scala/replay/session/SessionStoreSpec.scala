package replay.session

import java.nio.file.Files
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.model.ReplayError
import replay.store.DataLayout

class SessionStoreSpec extends AnyWordSpec with Matchers {

  private val Agent = "agent-a"

  // The store of one agent. Every fixture has a data root of its own.
  private final class Fixture {
    private val settings =
      TestSettings.load(Map("dataRoot" -> Files.createTempDirectory("replay-session-store-spec").toString))
    private val adapter = mock(classOf[ReplayAdapter])
    doReturn(Agent).when(adapter).name
    val layout = new DataLayout(replaySettings = settings, replayAdapter = adapter)
    val store = new SessionStore(dataLayout = layout, replaySettings = settings, replayAdapter = adapter)

    def saved(states: SessionState*): Unit =
      states.map(store.save).distinct shouldBe Vector(Right(()))
  }

  private def state(session: String, agent: String, startedAt: String): SessionState = SessionState(
    schemaVersion = SessionState.SchemaVersion,
    session = session,
    agent = agent,
    hours = Vector("2026112710", "2026112711"),
    fingerprint = "5f2a9c",
    options = Map("from" -> "2026112710", "to" -> "2026112712"),
    startedAt = startedAt
  )

  private def ownState(session: String): SessionState =
    state(session = session, agent = Agent, startedAt = "2026-11-27T12:00:00")

  "SessionStore" should {
    "save a session in a folder of its own and load it back by its id" in {
      val fixture = new Fixture
      val saved = ownState("20261127-120000-00ff")

      fixture.store.save(saved) shouldBe Right(())

      Files.isRegularFile(fixture.layout.sessionDirectory("20261127-120000-00ff").resolve("session.json")) shouldBe true
      fixture.store.load("20261127-120000-00ff") shouldBe Right(saved)
    }

    "load the session of this agent that started last when asked for the latest" in {
      val fixture = new Fixture
      val newest = state(session = "20261127-120000-00ff", agent = Agent, startedAt = "2026-11-27T12:00:00")
      fixture.saved(
        state(session = "20261126-235959-ffff", agent = Agent, startedAt = "2026-11-26T23:59:59"),
        newest,
        state(session = "20261127-090000-aaaa", agent = Agent, startedAt = "2026-11-27T09:00:00"),
        // All agents share the sessions folder. A later session of another agent is not this agent's latest.
        state(session = "20261128-080000-0001", agent = "agent-b", startedAt = "2026-11-28T08:00:00"),
        // The folders of replayRun and replaySync are not sessions, however late their names sort.
        ownState(s"${SessionStore.AdhocPrefix}20261128-000000-0000"),
        ownState(s"${SessionStore.SyncPrefix}20261128-000000-0000")
      )

      fixture.store.load("latest") shouldBe Right(newest)
    }

    "tell two sessions of the same second apart by the time they started, not by their ids" in {
      val fixture = new Fixture
      val second = state(session = "20261127-120000-0001", agent = Agent, startedAt = "2026-11-27T12:00:00.900")
      fixture.saved(
        state(session = "20261127-120000-ffff", agent = Agent, startedAt = "2026-11-27T12:00:00.100"),
        second
      )

      fixture.store.load("latest") shouldBe Right(second)
    }

    "refuse the latest session when this agent has none" in {
      val empty = new Fixture
      val adhocOnly = new Fixture
      adhocOnly.saved(ownState(s"${SessionStore.AdhocPrefix}20261128-000000-0000"))
      val otherAgentOnly = new Fixture
      otherAgentOnly.saved(state(
        session = "20261128-080000-0001",
        agent = "agent-b",
        startedAt = "2026-11-28T08:00:00"
      ))

      Vector(empty, adhocOnly, otherAgentOnly).map(_.store.load("latest")).distinct shouldBe
        Vector(Left(ReplayError.Setup("there is no earlier session of agent 'agent-a'")))
    }

    "refuse a session that was never saved" in {
      val fixture = new Fixture
      val file = fixture.layout.sessionDirectory("20200101-000000-0000").resolve("session.json")

      fixture.store.load("20200101-000000-0000") shouldBe Left(
        ReplayError.Setup(s"session '20200101-000000-0000' cannot be read: java.nio.file.NoSuchFileException: $file")
      )
    }

    "refuse a session whose state is not a session state" in {
      val fixture = new Fixture
      val directory = fixture.layout.sessionDirectory("20261127-120000-00ff")
      Files.createDirectories(directory)
      Files.writeString(directory.resolve("session.json"), """{"session":"20261127-120000-00ff"}""")

      fixture.store.load("20261127-120000-00ff") match {
        case Left(error: ReplayError.Setup) =>
          error.message should startWith("session '20261127-120000-00ff' cannot be read: ")
        case other => fail(s"expected a setup error, got $other")
      }
    }

    "refuse a session of another agent, also when it is asked for by its id" in {
      val fixture = new Fixture
      fixture.saved(state(session = "20261128-080000-0001", agent = "agent-b", startedAt = "2026-11-28T08:00:00"))

      fixture.store.load("20261128-080000-0001") shouldBe Left(
        ReplayError.Setup("session '20261128-080000-0001' belongs to agent 'agent-b', not to 'agent-a'")
      )
    }

    "refuse a session that another version of the tool wrote" in {
      val fixture = new Fixture
      fixture.saved(ownState("20261127-120000-00ff").copy(schemaVersion = SessionState.SchemaVersion + 1))

      fixture.store.load("20261127-120000-00ff") shouldBe Left(
        ReplayError.Setup(
          s"session '20261127-120000-00ff' cannot be read: it was written with schema version " +
            s"${SessionState.SchemaVersion + 1}, this tool reads version ${SessionState.SchemaVersion}"
        )
      )
    }

    "make an id of the date, the time and four hex digits" in {
      (new Fixture).store.newId() should fullyMatch regex """\d{8}-\d{6}-[0-9a-f]{4}"""
    }
  }
}
