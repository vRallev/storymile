package software.ralf.storymile.http

/** An HTTP result or an expected failure while receiving or decoding it. */
sealed interface HttpResponse<out T : Any> {
  /** A decoded 2xx response. */
  data class Success<T : Any>(
    /** The value decoded from the response body. */
    val data: T,
    /** The received HTTP status. */
    val statusCode: Int = 200,
  ) : HttpResponse<T>

  /** A 3xx response surfaced by the platform. */
  data class Redirect(
    /** The received HTTP status. */
    val statusCode: Int,
    /** The Location header, which can be absent or relative. */
    val location: String? = null,
  ) : HttpResponse<Nothing>

  /** A failure without decoded response data. */
  sealed interface Error : HttpResponse<Nothing> {
    /** An unsuccessful status. Browsers can return zero for an opaque redirect. */
    data class Http(
      /** The status reported by the client. */
      val statusCode: Int,
    ) : Error

    /** A connection, timeout or response transfer failure. Caller cancellation propagates. */
    data class Transport(
      /** The original transport failure. */
      val cause: Throwable,
    ) : Error

    /** A successful response whose body does not match the expected data. */
    data class Decoding(
      /** The original decoder failure. */
      val cause: IllegalArgumentException,
      /** Whether the failed body came from a retry that requested no compression. */
      val afterUncompressedRetry: Boolean = false,
    ) : Error
  }
}
