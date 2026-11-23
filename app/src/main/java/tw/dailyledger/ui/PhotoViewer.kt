package tw.dailyledger.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers // [R3B]
import kotlinx.coroutines.withContext // [R3B]
import tw.dailyledger.data.Entry
import tw.dailyledger.data.EntryType
import tw.dailyledger.dayLabel
import tw.dailyledger.formatMoney
import androidx.compose.ui.draw.clipToBounds
import java.io.File

/*
 * [R2B] 收據照片全螢幕檢視：完整顯示（不裁切）、兩指縮放、點兩下放大／還原、左右滑看同一筆的其他照片。
 * 從收據牆打開時帶紀錄 id（標題列有「開啟紀錄」）；從記帳畫面打開時直接帶檔名（紀錄可能還沒存）。
 */

/** NavHost 裡的路由樣式 */
const val PHOTO_VIEWER_ROUTE = "photos?entry={entry}&names={names}&start={start}"

/** 開啟收據檢視：entryId 是收據牆用的；names 是記帳畫面用的（還沒存檔的照片也看得到） */
fun photoViewerRoute(entryId: Long = 0, names: List<String> = emptyList(), start: Int = 0): String = buildString {
    append("photos?entry=$entryId&start=${start.coerceAtLeast(0)}")
    // 沒有檔名時不帶這個參數（用預設的空字串），避免空值的查詢參數對不到路由
    if (names.isNotEmpty()) append("&names=" + Uri.encode(names.joinToString("|")))
}

private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

@Composable
fun PhotoViewerScreen(entryId: Long, namesArg: String, start: Int) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val lk = LocalLookup.current
    val fromWall = namesArg.isBlank() && entryId > 0
    var entry by remember { mutableStateOf<Entry?>(null) }
    var loaded by remember { mutableStateOf(!fromWall) }
    LaunchedEffect(entryId) {
        if (fromWall) {
            entry = repo.dao.entry(entryId)
            loaded = true
        }
    }
    val names = remember(namesArg, entry) {
        if (fromWall) entry?.photoList.orEmpty() else namesArg.split('|').filter { it.isNotBlank() }
    }
    // 照片底下的說明：日期・分類・金額（從收據牆打開時才有）
    val caption = entry?.let { e ->
        val what = if (e.type == EntryType.TRANSFER) "轉帳" else lk.categoryLabel(e.categoryId)
        "${dayLabel(e.epochDay.toDate())}・$what・${formatMoney(e.amount, lk.currencyOf(e.accountId))}"
    }
    if (!loaded || names.isEmpty()) {
        SubScreen(title = "收據照片") { padding ->
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                if (!loaded) CircularProgressIndicator() else EmptyHint("找不到這筆紀錄的收據照片", "照片可能已經被移除")
            }
        }
        return
    }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, names.size - 1)) { names.size }
    val scope = rememberCoroutineScope()
    var zoomed by remember { mutableStateOf(false) }
    LaunchedEffect(pager.currentPage) { zoomed = false }
    val page = pager.currentPage
    // [R3B] 旋轉過的照片：檔名 → 版本（換版本才會重新載入圖片）
    var versions by remember { mutableStateOf(mapOf<String, Int>()) }
    var rotating by remember { mutableStateOf(false) }
    SubScreen(
        title = if (names.size > 1) "收據 ${page + 1}／${names.size}" else "收據",
        // [FINAL2] 換成編輯畫面（不疊在檢視上面）：在那裡刪掉這筆後會回到收據牆，不會停在「找不到照片」
        actions = {
            // [R3B] 匯入時已照 EXIF 轉正；還是轉錯（或舊照片）時，可以在這裡向右轉 90 度，直接覆寫照片檔
            HeaderTextButton("旋轉") {
                if (rotating) return@HeaderTextButton
                val name = names.getOrNull(page) ?: return@HeaderTextButton
                rotating = true
                // 寫檔放在 repo.scope：離開這頁也會寫完，不會留下寫到一半的照片
                repo.scope.launch {
                    val ok = rotateReceipt(File(repo.receiptsDir, name))
                    withContext(Dispatchers.Main) {
                        if (ok) versions = versions + (name to (versions[name] ?: 0) + 1)
                        rotating = false
                        UiMessages.show(if (ok) "已向右轉 90 度" else "這張照片轉不了，請稍後再試")
                    }
                }
            }
            if (fromWall) HeaderTextButton("開啟紀錄") {
                nav.popBackStack()
                nav.navigate(Routes.entry(id = entryId))
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .background(Color.Black),
        ) {
            HorizontalPager(
                state = pager,
                // 放大時拖曳是移動照片，不換張；縮回原尺寸才能左右滑
                userScrollEnabled = !zoomed,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { p ->
                ZoomableImage(
                    file = File(repo.receiptsDir, names[p]),
                    version = versions[names[p]] ?: 0, // [R3B]
                    description = "收據照片 ${p + 1}／${names.size}" + (caption?.let { "，$it" } ?: ""),
                    active = p == pager.currentPage,
                    onZoomedChange = { if (p == pager.currentPage) zoomed = it },
                )
            }
            // 底部：上一張／說明／下一張（讀螢幕軟體或不方便滑動時用按鈕換張）
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (names.size > 1) {
                    IconButton(onClick = { scope.launch { pager.animateScrollToPage(page - 1) } }, enabled = page > 0) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "上一張",
                            tint = if (page > 0) Color.White else Color.White.copy(alpha = 0.38f),
                        )
                    }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
                Text(
                    // [R3B] 多張時也保留縮放提示
                    caption ?: (if (names.size > 1) "第 ${page + 1} 張，共 ${names.size} 張・兩指縮放" else "兩指縮放、點兩下放大"),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (names.size > 1) {
                    IconButton(onClick = { scope.launch { pager.animateScrollToPage(page + 1) } }, enabled = page < names.size - 1) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "下一張",
                            tint = if (page < names.size - 1) Color.White else Color.White.copy(alpha = 0.38f),
                        )
                    }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
            }
        }
    }
}

/** 可縮放的照片：一指在原尺寸時不攔截（讓外層左右換張），兩指或已放大時才處理縮放與移動 */
@Composable
private fun ZoomableImage(file: File, version: Int, description: String, active: Boolean, onZoomedChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var failed by remember { mutableStateOf(false) }
    // 換到別張時還原
    LaunchedEffect(active) {
        if (!active) {
            scale = 1f
            offset = Offset.Zero
        }
    }
    // [R3B] 旋轉後回到原尺寸
    LaunchedEffect(version) {
        scale = 1f
        offset = Offset.Zero
    }
    val zoomedNow = scale > 1.01f
    LaunchedEffect(zoomedNow) { onZoomedChange(zoomedNow) }
    // 照片存檔時長邊是 1600px：用原尺寸載入，放大才看得清楚
    // [R3B] 旋轉後同一個檔名要重新讀：快取鍵帶版本與修改時間，不會拿到旋轉前的圖
    val request = remember(file, version) {
        ImageRequest.Builder(context)
            .data(file)
            .size(coil.size.Size.ORIGINAL)
            .memoryCacheKey("${file.path}#$version#${file.lastModified()}")
            .build()
    }
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds() // [FINAL2] 放大後不蓋到底下的說明列
            .pointerInput(Unit) {
                var lastTapAt = 0L
                var lastTapPos = Offset.Zero
                fun clamp(o: Offset, s: Float, box: IntSize): Offset {
                    val maxX = box.width * (s - 1f) / 2f
                    val maxY = box.height * (s - 1f) / 2f
                    return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var multi = false
                    var moved = false
                    var last: PointerEvent? = null
                    do {
                        val event = awaitPointerEvent()
                        last = event
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) multi = true
                        if (!moved && event.changes.any { (it.position - down.position).getDistance() > viewConfiguration.touchSlop }) moved = true
                        if (pressed >= 2 || scale > 1.01f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val newScale = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                            if (newScale <= 1.01f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                // 以兩指中間為中心縮放
                                val c = if (centroid.isSpecified) centroid - Offset(size.width / 2f, size.height / 2f) else Offset.Zero
                                val z = newScale / scale
                                offset = clamp(c * (1f - z) + offset * z + pan, newScale, size)
                                scale = newScale
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    // 點兩下：放大到 2.5 倍，再點兩下還原
                    val up = last?.changes?.firstOrNull()
                    if (!multi && !moved && up != null && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                        val near = (down.position - lastTapPos).getDistance() < viewConfiguration.touchSlop * 4
                        if (up.uptimeMillis - lastTapAt < viewConfiguration.doubleTapTimeoutMillis && near) {
                            if (scale > 1.01f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                val c = down.position - Offset(size.width / 2f, size.height / 2f)
                                offset = clamp(c * (1f - DOUBLE_TAP_ZOOM), DOUBLE_TAP_ZOOM, size)
                                scale = DOUBLE_TAP_ZOOM
                            }
                            lastTapAt = 0L
                        } else {
                            lastTapAt = up.uptimeMillis
                            lastTapPos = down.position
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            contentDescription = description,
            contentScale = ContentScale.Fit,
            onError = { failed = true },
            onSuccess = { failed = false },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
        if (failed) {
            Text("這張照片讀不到", color = Color.White, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/**
 * [R3B] 把收據照片向右轉 90 度後覆寫原檔。先寫到同資料夾的暫存檔再換名，寫到一半失敗不會弄壞原本的照片。
 * 檔名不變，紀錄不用改；其他畫面的縮圖用檔案修改時間當快取鍵，回去時會重新讀。
 */
private suspend fun rotateReceipt(file: File): Boolean = withContext(Dispatchers.IO) {
    val tmp = File(file.parentFile, file.name + ".rotating")
    try {
        if (!file.exists()) return@withContext false
        val src = android.graphics.BitmapFactory.decodeFile(file.path) ?: return@withContext false
        val m = android.graphics.Matrix().apply { setRotate(90f) }
        val rotated = android.graphics.Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (rotated !== src) src.recycle()
        val ok = tmp.outputStream().use { rotated.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        rotated.recycle()
        ok && tmp.renameTo(file)
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (t: Throwable) {
        false
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}
