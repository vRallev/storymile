package software.ralf.storymile.templates

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.template.Template

/** Shared slots for compact and expanded layouts. Each renderer adapts its own content. */
data class AppTemplate(
  /** Main feature content, using all available space when other slots are absent. */
  val content: BaseModel,
  /**
   * App tabs. The renderer reads [LocalTabPlacement] and provides its height at the bottom or width
   * at the start. The template fills the other dimension. At the start, the rail extends behind
   * playback.
   */
  val tabs: BaseModel? = null,
  /**
   * Persistent bottom sheet above bottom tabs or across the expanded bottom edge. The template
   * measures this content, adds space for bottom tabs, and controls sheet interactions.
   */
  val playback: BaseModel? = null,
  /**
   * Content shown when [playback] expands. It fills the sheet and covers content and tabs. When
   * absent, the playback bar stays collapsed.
   */
  val expandedPlayback: BaseModel? = null,
  /**
   * Foreground layer above all other slots. Its renderer owns modality, scrims, focus, dismissal,
   * and back handling.
   */
  val overlay: BaseModel? = null,
) : Template
