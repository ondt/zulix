package dev.ondt.zulix.core.api

import dev.ondt.zulix.core.model.Gif
import dev.ondt.zulix.core.model.GifPage
import dev.ondt.zulix.core.model.GifProvider
import dev.ondt.zulix.core.model.GifSource
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Finds GIFs at the service the organization has (tenor_network.ts, klipy_network.ts and giphy_network.ts), which gets
 * the server's key for it, the words searched for and the language, and nothing about the account.
 */
class GifApi(private val client: HttpClient) {
    /**
     * The GIFs for [query], or the popular ones if it's empty, from [next] of the page before. [language] is as the
     * account has it, and [region] is where it's mostly spoken, such as "US". Throws what [ZulipApi] does.
     */
    suspend fun find(source: GifSource, query: String, next: String?, language: String, region: String): GifPage = when (source.provider) {
        GifProvider.TENOR -> tenor("https://tenor.googleapis.com/v2", source, query, next, language) { parameter("client_key", "Zulix") }

        // Made to be asked like Tenor.
        GifProvider.KLIPY -> tenor("https://api.klipy.com/v2", source, query, next, language.substringBefore('-') + "_" + region)

        GifProvider.GIPHY -> giphy(source, query, next, language)
    }

    private suspend fun tenor(
        url: String,
        source: GifSource,
        query: String,
        next: String?,
        locale: String,
        more: HttpRequestBuilder.() -> Unit = {},
    ): GifPage {
        val answer = client.get(if (query.isEmpty()) "$url/featured" else "$url/search") {
            parameter("key", source.key)
            parameter("limit", PAGE)
            parameter("media_filter", "tinygif,mediumgif")
            parameter("locale", locale)
            parameter("contentfilter", source.rating.filter)
            if (query.isNotEmpty()) parameter("q", query)
            next?.let { parameter("pos", it) }
            more()
        }.checked { body<TenorAnswer>() }
        val gifs = answer.results.map { Gif(it.formats.small.url, it.formats.medium.url, it.description) }
        return GifPage(gifs, answer.next.takeIf { it.isNotEmpty() && gifs.isNotEmpty() })
    }

    private suspend fun giphy(source: GifSource, query: String, next: String?, language: String): GifPage {
        val url = "https://api.giphy.com/v1/gifs"
        val from = next?.toInt() ?: 0
        val answer = client.get(if (query.isEmpty()) "$url/trending" else "$url/search") {
            parameter("api_key", source.key)
            parameter("limit", PAGE)
            parameter("offset", from)
            parameter("rating", source.rating.apiValue)
            parameter("fields", "title,images.downsized_medium,images.fixed_height")
            if (query.isNotEmpty()) {
                parameter("q", query)
                parameter("lang", language)
            }
        }.checked { body<GiphyAnswer>() }
        val gifs = answer.data.map { Gif(it.images.preview.url, it.images.medium.url, it.title) }
        val after = from + PAGE
        return GifPage(gifs, "$after".takeIf { after < answer.pagination.total && gifs.isNotEmpty() })
    }

    private suspend fun <T> HttpResponse.checked(read: suspend HttpResponse.() -> T): T {
        if (!status.isSuccess()) {
            throw ZulipException(
                "HTTP_${status.value}",
                "The service answered with HTTP ${status.value}.",
                status.value,
            )
        }
        return reading { read() }
    }

    @Serializable
    private class TenorAnswer(val results: List<TenorGif>, val next: String = "")

    @Serializable
    private class TenorGif(
        @SerialName("content_description") val description: String = "",
        @SerialName("media_formats") val formats: TenorFormats,
    )

    @Serializable
    private class TenorFormats(@SerialName("tinygif") val small: Picture, @SerialName("mediumgif") val medium: Picture)

    @Serializable
    private class GiphyAnswer(val data: List<GiphyGif>, val pagination: Pagination)

    @Serializable
    private class GiphyGif(val title: String = "", val images: GiphyImages)

    @Serializable
    private class GiphyImages(@SerialName("fixed_height") val preview: Picture, @SerialName("downsized_medium") val medium: Picture)

    @Serializable
    private class Picture(val url: String)

    @Serializable
    private class Pagination(@SerialName("total_count") val total: Int)

    private companion object {
        /** As many as the web app asks for at once. */
        const val PAGE = 15
    }
}
