package software.ralf.storymile.permissions

import kotlinx.coroutines.flow.StateFlow

/** The presentation side of the permission queue. Only one renderer can claim a prompt. */
interface PermissionDialogs {
  /** The next eligible prompt, or null while a dialog is open. */
  val next: StateFlow<Prompt?>

  /** Recheck grants when the activity resumes, including after a trip to Settings. */
  fun refresh()

  /** Reserve a still-current prompt just before showing the system dialog. */
  fun claim(prompt: Prompt): Boolean

  /** Remember an attempt only after Android accepted the launch. */
  fun launched(prompt: Prompt)

  /** Recheck Android and release the matching dialog after a result or failed launch. */
  fun finish(id: String)

  /** Identify each attempt across activity recreation and stale result delivery. */
  data class Prompt(val id: String, val permission: Permission)
}
