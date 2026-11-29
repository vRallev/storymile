package software.ralf.storymile.launchanimation

/** Startup work that must be ready before the launch animation can reveal app content. */
fun interface LaunchBlocker {
  /**
   * Waits after application scope registration. Blockers run concurrently and must not rely on each
   * other's completion. The reveal can proceed once all blockers are ready and content has drawn.
   */
  suspend fun awaitReady()
}
