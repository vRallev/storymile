package software.ralf.storymile.podcast

import software.ralf.storymile.http.HttpResponse

/** Follows at most five safe redirects for feeds and resources linked from them. */
internal suspend inline fun <T : Any> followRssRedirects(
  initialUrl: String,
  request: (url: String) -> HttpResponse<T>,
): HttpResponse<T> {
  var url =
    requireNotNull(RssUrl.normalize(initialUrl.trim())) {
      "Expected an absolute HTTP(S) URL without credentials."
    }
  val visited = mutableSetOf(url)
  while (true) {
    val response = request(url)
    if (response !is HttpResponse.Redirect) {
      return response
    }
    if (visited.size > 5 || response.statusCode !in listOf(301, 302, 303, 307, 308)) {
      return response
    }
    val destination =
      response.location?.let { RssUrl.resolve(baseUrl = url, reference = it) } ?: return response
    if (
      (url.startsWith("https:", ignoreCase = true) &&
        destination.startsWith("http:", ignoreCase = true)) || !visited.add(destination)
    ) {
      return response
    }
    url = destination
  }
}
