package software.ralf.storymile.http

/** Sends HTTP GET requests for decoded data or a streamed body. */
interface HttpClient {
  /**
   * Sends a GET with encoded query [parameters]. Calls [decode] only for a 2xx response.
   *
   * [decode] must throw [IllegalArgumentException] for invalid response data. These failures become
   * [HttpResponse.Error.Decoding]. Cancellation and other programming errors propagate. Redirects
   * are not followed. Browsers can hide their status and headers; these responses become
   * [HttpResponse.Error.Http] with status 0.
   *
   * If [retryUncompressed] is true, supported clients retry once with compression disabled after a
   * recognized response decompression failure.
   */
  suspend fun <T : Any> get(
    url: String,
    parameters: Map<String, String> = emptyMap(),
    retryUncompressed: Boolean = false,
    decode: (String) -> T,
  ): HttpResponse<T>

  /**
   * Follows redirects and runs [onResponse] while the body is open. Pass a non-negative [start] to
   * request a byte range. An optional [endInclusive] bounds the range at or after [start]. Servers
   * can return a full response, so inspect the response status. Pass a strong ETag in [ifRange]
   * with [start] to request a full response if the resource changed.
   */
  suspend fun getStream(
    url: String,
    start: Long?,
    endInclusive: Long? = null,
    ifRange: String? = null,
    onResponse: suspend (StreamResponse) -> Unit,
  )

  /** Status, headers, and readable body of an open response. */
  interface StreamResponse {
    /** HTTP status of the final response. */
    val status: Int

    /** Returns the header value if it is available to the client. */
    fun header(name: String): String?

    /** Reads up to [maxBytes] bytes. Pass a positive limit. An empty array marks end of input. */
    suspend fun read(maxBytes: Int): ByteArray

    /**
     * Reads into the remaining space in [destination] starting at a valid byte index [offset].
     * Returns the number of bytes written, or zero at end of input. A short read can precede EOF.
     */
    suspend fun readInto(destination: ByteArray, offset: Int): Int {
      require(offset in destination.indices)
      val packet = read(destination.size - offset)
      packet.copyInto(destination = destination, destinationOffset = offset)
      return packet.size
    }
  }
}
