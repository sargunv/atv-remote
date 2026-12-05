package dev.sargunv.atvremote.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.atv_ffi.AtvException

@OptIn(ExperimentalCoroutinesApi::class)
class AtvSessionManagerTest {
  private val backend = FakeBackend()

  /**
   * Let in-flight work finish. The manager runs in `backgroundScope`, whose delays
   * `advanceUntilIdle` doesn't advance, so move virtual time forward explicitly.
   */
  private fun TestScope.settle() {
    advanceTimeBy(SETTLE_MS)
    runCurrent()
  }

  private fun TestScope.manager(store: DeviceStore, discovery: AppleTvDiscovery = FakeDiscovery()) =
    AtvSessionManager(store, discovery, backend, appIconRepository = null, scope = backgroundScope)

  @Test
  fun connectsToTheActiveDeviceAndRoutesCommandsToIt() = runTest {
    val manager = manager(FakeDeviceStore(tv("a"), tv("b"), activeDeviceId = "b"))
    settle()

    assertEquals(ConnectionState.Connected, manager.state.value.connectionState)
    assertEquals("b", manager.state.value.activeDevice?.id)

    manager.pressButton(RemoteButton.Home)
    settle()
    assertEquals(listOf("connect host-b", "connected host-b", "press host-b Home"), backend.log)
  }

  @Test
  fun switchingDevicesWhileConnectingCancelsTheOldAttempt() = runTest {
    backend.connectDelayMs = { if (it == "host-b") 8_000 else 1_000 }
    val store = FakeDeviceStore(tv("a"), tv("b"), activeDeviceId = "b")
    val manager = manager(store)
    advanceTimeBy(2_000)

    store.setActiveDeviceId("a")
    settle()
    manager.pressButton(RemoteButton.Home)
    settle()

    assertEquals("a", manager.state.value.activeDevice?.id)
    assertEquals(ConnectionState.Connected, manager.state.value.connectionState)
    assertEquals(
      listOf(
        "connect host-b",
        "cancel host-b",
        "connect host-a",
        "connected host-a",
        "press host-a Home",
      ),
      backend.log,
    )
  }

  @Test
  fun switchingFromAConnectedDeviceClosesItBeforeConnectingTheNext() = runTest {
    val store = FakeDeviceStore(tv("a"), tv("b"), activeDeviceId = "a")
    val manager = manager(store)
    settle()

    store.setActiveDeviceId("b")
    settle()
    manager.pressButton(RemoteButton.Home)
    settle()

    assertEquals(
      listOf(
        "connect host-a",
        "connected host-a",
        "close host-a",
        "connect host-b",
        "connected host-b",
        "press host-b Home",
      ),
      backend.log,
    )
  }

  @Test
  fun companionDropKeepsAirPlayUntilTheReconnect() = runTest {
    val store = FakeDeviceStore(tv("a", airplayCredentials = "ap-a"), activeDeviceId = "a")
    val manager = manager(store)
    settle()

    backend.companion("host-a").drop()
    advanceTimeBy(500)
    runCurrent()
    assertEquals(ConnectionState.Disconnected, manager.state.value.connectionState)
    manager.nextTrack()
    runCurrent()
    assertEquals("airplay next host-a", backend.log.last())

    settle()
    assertEquals(ConnectionState.Connected, manager.state.value.connectionState)
    assertEquals(
      listOf(
        "connect host-a",
        "connected host-a",
        "airplay connected host-a",
        "airplay next host-a",
        "airplay close host-a",
        "close host-a",
        "connect host-a",
        "connected host-a",
        "airplay connected host-a",
      ),
      backend.log,
    )
  }

  @Test
  fun portFoundWhileWaitingIsSavedInPlace() = runTest {
    val a = tv("a", companionPort = null)
    val store = FakeDeviceStore(a, tv("b"), activeDeviceId = "a")
    val discovery = FakeDiscovery()
    manager(store, discovery)
    advanceTimeBy(500)

    // The port turns up on mDNS while the manager waits for it.
    discovery.devices.value = listOf(discovered(a, companionPort = 49155))

    // Something else edits the record while the connection is in flight.
    store.updateDevice("a") { it.copy(name = "Renamed") }
    settle()

    assertEquals(49155, backend.companion("host-a").port)
    assertEquals(49155, store.device("a").companionPort)
    assertEquals("Renamed", store.device("a").name)
    assertEquals("a", store.settings.value.activeDeviceId)
  }

  @Test
  fun rePairingReconnectsWithTheNewCredentials() = runTest {
    backend.connectFailure = { _, creds ->
      if (creds == "old") AtvException.AuthenticationFailed("bad creds") else null
    }
    val store = FakeDeviceStore(tv("a", credentials = "old"), activeDeviceId = "a")
    val manager = manager(store)
    settle()
    assertEquals(ConnectionState.Error, manager.state.value.connectionState)

    store.saveDevice(store.device("a").copy(companionCredentials = "new"))
    settle()

    assertEquals(ConnectionState.Connected, manager.state.value.connectionState)
    assertEquals("new", backend.companion("host-a").credentials)
  }

  @Test
  fun aFailedConnectRetriesWhenTheDeviceReappearsOnMdns() = runTest {
    var reachable = false
    backend.connectFailure = { _, _ -> if (reachable) null else AtvException.Unreachable("off") }
    val a = tv("a")
    val discovery = FakeDiscovery()
    val manager = manager(FakeDeviceStore(a, activeDeviceId = "a"), discovery)
    advanceTimeBy(1_500)
    runCurrent()
    assertEquals(ConnectionState.Error, manager.state.value.connectionState)

    reachable = true
    discovery.devices.value = listOf(discovered(a, companionPort = 49153))
    advanceTimeBy(1_500)
    runCurrent()

    assertEquals(ConnectionState.Connected, manager.state.value.connectionState)
  }

  @Test
  fun aFailedConnectRetriesAfterABackoff() = runTest {
    var attempts = 0
    backend.connectFailure = { _, _ ->
      attempts++
      if (attempts == 1) AtvException.Timeout("no answer") else null
    }
    val manager = manager(FakeDeviceStore(tv("a"), activeDeviceId = "a"))
    settle()

    assertEquals(ConnectionState.Connected, manager.state.value.connectionState)
    assertEquals(2, attempts)
  }

  @Test
  fun aPortAlreadyOnMdnsIsSaved() = runTest {
    val a = tv("a", companionPort = null)
    val store = FakeDeviceStore(a, activeDeviceId = "a")
    manager(store, FakeDiscovery(discovered(a, companionPort = 49155)))
    settle()

    assertEquals(49155, store.device("a").companionPort)
  }

  @Test
  fun switchingDevicesDropsThePreviousDevicesData() = runTest {
    backend.configure = {
      if (it.host == "host-a") {
        it.nowPlayingInfo = CompanionNowPlayingInfo(title = "A show")
        it.upNext = UpNextPageData(listOf(UpNextEntry(identifier = "a1", title = "A next")))
        it.apps = listOf(AppEntry("com.a", "A app"))
      } else {
        it.apps = listOf(AppEntry("com.b", "B app"))
      }
    }
    val store = FakeDeviceStore(tv("a"), tv("b"), activeDeviceId = "a")
    val manager = manager(store)
    settle()
    manager.refreshUpNext()
    settle()
    assertEquals("A show", manager.state.value.nowPlaying.title)
    assertEquals(1, manager.state.value.upNextItems.size)

    store.setActiveDeviceId("b")
    settle()

    assertEquals(null, manager.state.value.nowPlaying.title)
    assertEquals(emptyList<UpNextEntry>(), manager.state.value.upNextItems)
    assertEquals(listOf("com.b"), manager.state.value.apps.map { it.bundleId })
  }

  @Test
  fun aRefreshForThePreviousDeviceDoesNotLandInTheNextOne() = runTest {
    backend.configure = {
      if (it.host == "host-a") {
        it.apps = listOf(AppEntry("com.a", "A app"))
      } else {
        it.apps = listOf(AppEntry("com.b", "B app"))
      }
    }
    val store = FakeDeviceStore(tv("a"), tv("b"), activeDeviceId = "a")
    val manager = manager(store)
    settle()

    backend.companion("host-a").appListDelayMs = 5_000
    manager.refreshAppsAndAccounts()
    advanceTimeBy(100)
    store.setActiveDeviceId("b")
    settle()

    assertEquals(listOf("com.b"), manager.state.value.apps.map { it.bundleId })
  }

  @Test
  fun anEmptyAirPlayUpdateKeepsCompanionNowPlaying() = runTest {
    backend.configure = { it.nowPlayingInfo = CompanionNowPlayingInfo(title = "From Companion") }
    backend.airplayNowPlaying = flow {
      emit(NowPlayingState())
      awaitCancellation()
    }
    val manager =
      manager(FakeDeviceStore(tv("a", airplayCredentials = "ap-a"), activeDeviceId = "a"))
    settle()

    assertEquals("From Companion", manager.state.value.nowPlaying.title)
  }

  private companion object {
    const val SETTLE_MS = 20_000L
  }
}
