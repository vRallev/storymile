package software.ralf.storymile.permissions

/** When the app may ask for a missing permission. */
enum class RequestPolicy {
  /** Show an automatic prompt at most once across profiles and app launches. */
  ASK_ONCE,

  /** The user explicitly requested the feature and can retry a previous denial. */
  USER_INITIATED,
}
