/*
 * YAWS Trending
 *
 * This file is part of YAWS, a fork of Flow (https://github.com/Flow-Tube/Flow), GPL-3.0.
 *
 * YouTube retired its public Trending page in 2025 and the old FEtrending browse answers anonymous
 * clients with errors or an empty page. YAWS rebuilds "what is trending now" from what still works
 * anonymously, for the viewer's trending region (India by default):
 *  - "Trending now": the most viewed videos uploaded today and this week across broad queries,
 *    ranked by views (InnerTube search sorted by view count with an upload-date filter);
 *  - "Trending music videos": YouTube Music's trending video chart for the region.
 */
package io.github.aedev.flow.ui.yaws

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.aedev.flow.data.local.PlayerPreferences
import io.github.aedev.flow.data.model.Video
import io.github.aedev.flow.innertube.YouTube
import io.github.aedev.flow.innertube.YouTubeSearchParams
import io.github.aedev.flow.innertube.pages.search.resultVideos
import io.github.aedev.flow.ui.components.layout.topbar.FlowTopBar
import io.github.aedev.flow.utils.formatViewCount
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first

/** What the Trending screen shows once loaded. */
data class TrendingContent(
    val now: List<Video> = emptyList(),
    val music: List<Video> = emptyList(),
    val musicTitle: String? = null,
    val region: String = "IN",
)

/** Broad queries whose most-viewed recent uploads add up to "what's trending" in a region. */
private val TRENDING_QUERIES =
    listOf("trending", "viral video", "new song", "official trailer", "news today", "comedy", "cricket", "gaming")

object TrendingRepository {
    private var cached: Pair<Long, TrendingContent>? = null
    private const val CACHE_MS = 15 * 60 * 1000L

    suspend fun load(
        region: String,
        force: Boolean = false,
    ): TrendingContent {
        val hit = cached
        if (!force && hit != null && System.currentTimeMillis() - hit.first < CACHE_MS && hit.second.region == region) return hit.second
        val today =
            YouTubeSearchParams.build(
                sortBy = YouTubeSearchParams.SortBy.VIEW_COUNT,
                contentType = YouTubeSearchParams.ContentType.VIDEO,
                uploadDate = YouTubeSearchParams.UploadDate.TODAY,
            )
        val week =
            YouTubeSearchParams.build(
                sortBy = YouTubeSearchParams.SortBy.VIEW_COUNT,
                contentType = YouTubeSearchParams.ContentType.VIDEO,
                uploadDate = YouTubeSearchParams.UploadDate.THIS_WEEK,
            )
        val content =
            coroutineScope {
                val searches =
                    TRENDING_QUERIES.mapIndexed { index, query ->
                        async {
                            YouTube
                                .videoSearch(query, if (index % 2 == 0) today else week)
                                .getOrNull()
                                ?.resultVideos()
                                .orEmpty()
                                .take(8)
                        }
                    }
                val chart = async { YouTube.musicVideoChart(region).getOrNull() }
                val now =
                    searches
                        .awaitAll()
                        .flatten()
                        .filter { !it.isShort && !it.isUpcoming && it.id.isNotBlank() }
                        .distinctBy { it.id }
                        .sortedByDescending { it.viewCount }
                        .take(60)
                val musicChart = chart.await()
                TrendingContent(
                    now = now,
                    music = musicChart?.entries.orEmpty(),
                    musicTitle = musicChart?.title?.takeIf { it.isNotBlank() },
                    region = region,
                )
            }
        if (content.now.isNotEmpty() || content.music.isNotEmpty()) cached = System.currentTimeMillis() to content
        return content
    }
}

@Composable
fun TrendingScreen(
    onBack: () -> Unit,
    onVideoClick: (Video) -> Unit,
) {
    val context = LocalContext.current
    val preferences = remember(context) { PlayerPreferences(context) }
    var content by remember { mutableStateOf<TrendingContent?>(null) }
    var failed by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        failed = false
        val region = runCatching { preferences.trendingRegion.first() }.getOrDefault("IN")
        val loaded =
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { TrendingRepository.load(region, force = reload > 0) }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                android.util.Log.w("YawsTrending", "Trending load failed", t)
                null
            }
        content = loaded
        failed = loaded == null || (loaded.now.isEmpty() && loaded.music.isEmpty())
    }

    // YAWS v2: the list scrolls behind a blurred liquid-glass top bar.
    YawsScaffold(
        containerColor = Color.Transparent,
        topBar = {
            FlowTopBar(
                title = "Trending",
                subtitle = content?.region?.let { "Right now in ${regionName(it)}" },
                onBack = onBack,
            )
        },
    ) { padding ->
        YawsGlassBackdrop {
            val loaded = content
            when {
                loaded == null && !failed -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }

                failed -> {
                    Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Couldn't load trending videos.", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { reload++ }) { Text("Try again") }
                    }
                }

                loaded != null -> {
                    TrendingList(loaded, onVideoClick, padding.calculateTopPadding())
                }
            }
        }
    }
}

@Composable
private fun TrendingList(
    content: TrendingContent,
    onVideoClick: (Video) -> Unit,
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 140.dp, top = topPadding + 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (content.music.isNotEmpty()) {
            item(key = "music_header") { SectionHeader(content.musicTitle ?: "Trending music videos") }
            item(key = "music_row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(content.music.take(30), key = { "m_" + it.id }) { video ->
                        TrendingCard(video, rank = null, compact = true, onClick = { onVideoClick(video) })
                    }
                }
            }
        }
        if (content.now.isNotEmpty()) {
            item(key = "now_header") { SectionHeader("Trending now") }
            items(content.now.size, key = { "n_" + content.now[it].id }) { index ->
                val video = content.now[index]
                Box(Modifier.padding(horizontal = 16.dp)) {
                    TrendingCard(video, rank = index + 1, compact = false, onClick = { onVideoClick(video) })
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Whatshot, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TrendingCard(
    video: Video,
    rank: Int?,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    // YAWS v2.1 (performance): no per-card enter animation; it replayed a spring on every card each
    // time it scrolled back into view.
    run {
        Column(
            modifier =
                (if (compact) Modifier.width(220.dp) else Modifier.fillMaxWidth())
                    .glassPressBounce(interaction, pressedScale = 0.97f)
                    .liquidGlass(RoundedCornerShape(22.dp))
                    .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                    .padding(8.dp),
        ) {
            Box {
                AsyncImage(
                    model = video.thumbnailUrl,
                    contentDescription = video.title,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                if (rank != null) {
                    Box(
                        modifier =
                            Modifier
                                .padding(8.dp)
                                .liquidGlass(onVideo = true)
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text("#$rank", color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                video.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            val meta =
                listOfNotNull(
                    video.channelName.takeIf { it.isNotBlank() },
                    video.viewCount.takeIf { it > 0 }?.let { formatViewCount(it) + " views" },
                    video.uploadDate.takeIf { it.isNotBlank() },
                ).joinToString(" • ")
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
    }
}

private fun regionName(code: String): String = runCatching { java.util.Locale("", code).displayCountry }.getOrNull()?.ifBlank { null } ?: code

/** The "Trending" glass chip that opens this screen, placed first in the Home chip row. */
@Composable
fun TrendingChip(onClick: () -> Unit) {
    GlassChip(
        label = "Trending",
        onClick = onClick,
        height = 30.dp,
        fontSize = 13.sp,
        horizontalPadding = 10.dp,
        leading = { Icon(Icons.Outlined.Whatshot, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color(0xFFFF6A3D)) },
    )
}
