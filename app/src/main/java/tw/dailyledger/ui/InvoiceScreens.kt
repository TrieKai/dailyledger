package tw.dailyledger.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
// [R3F] 匯入、手電筒用到的
import androidx.compose.ui.semantics.contentDescription
import androidx.camera.core.Camera
import androidx.camera.core.TorchState
import kotlinx.coroutines.CancellationException
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.launch
import tw.dailyledger.data.Invoice
import tw.dailyledger.domain.EInvoice
import tw.dailyledger.domain.ParsedInvoice
import tw.dailyledger.formatMoney
import tw.dailyledger.shortDate
import java.util.concurrent.Executors

@Composable
fun InvoicesScreen() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val context = LocalContext.current
    // [R3F] 匯入、刪除都改在 repo.scope 做，這頁不需要自己的 scope
    // [R3F] null＝還在讀：讀到之前不畫空白提示（說明變長了，閃一下會很明顯）
    val invoicesOrNull by rememberFlow<List<Invoice>?>(null) { repo.dao.invoices() }
    val invoices = invoicesOrNull.orEmpty()
    // 記完帳回到清單時保留篩選
    var filter by rememberSaveable { mutableIntStateOf(0) }
    // [R3F] 匯入中：停用「匯入」並顯示進度；選檔前先說明要選哪個檔案
    var importing by remember { mutableStateOf(false) }
    var importHelp by remember { mutableStateOf(false) }
    val importCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        if (importing) return@rememberLauncherForActivityResult
        importing = true
        val resolver = context.contentResolver
        // [R3F] 匯入要做完：放在 repo.scope（離開頁面不會中斷）；讀檔失敗和讀不到發票分開說
        repo.scope.launch {
            try {
                val text = try {
                    resolver.openInputStream(uri)?.use { it.readBytes() }?.let { bytes ->
                        val utf8 = String(bytes, Charsets.UTF_8)
                        if (utf8.contains('�')) String(bytes, charset("Big5")) else utf8
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (text == null) {
                    UiMessages.show("無法讀取這個檔案", long = true)
                    return@launch
                }
                val parsed = EInvoice.parsePlatformCsv(text)
                if (parsed.isEmpty()) {
                    UiMessages.show("沒有讀到發票：請選財政部電子發票平台匯出的消費明細 CSV", long = true)
                    return@launch
                }
                var added = 0
                var linked = 0
                parsed.forEach { p ->
                    val r = repo.dao.insertInvoice(
                        Invoice(
                            number = p.number, epochDay = p.date.toEpochDay(), sellerId = p.sellerId, sellerName = p.sellerName,
                            total = p.totalCents, items = p.items.joinToString("\n"), source = 1,
                        ),
                    )
                    if (r > 0) {
                        added++
                        // [R3F] 已經用這張發票記過帳的：補上連結，「未記帳」的張數才正確
                        repo.dao.entryIdByInvoice(p.number)?.let {
                            repo.dao.linkInvoice(p.number, it)
                            linked++
                        }
                    }
                }
                UiMessages.show(
                    "讀到 ${parsed.size} 張，新增 $added 張" + (if (linked > 0) "（其中 $linked 張已記過帳）" else "") +
                        (if (added < parsed.size) "；${parsed.size - added} 張已在清單中" else ""),
                    long = true,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiMessages.show("匯入失敗，請再試一次", long = true)
            } finally {
                importing = false
            }
        }
    }
    val shown = when (filter) {
        1 -> invoices.filter { it.entryId == null }
        2 -> invoices.filter { it.entryId != null }
        else -> invoices
    }
    SubScreen(
        title = "電子發票",
        actions = {
            // [R3F] 匯入中停用（變淡，讀螢幕唸「已停用」）
            TextButton(onClick = { importHelp = true }, enabled = !importing) {
                Text(if (importing) "匯入中" else "匯入", color = onHeaderColor().copy(alpha = if (importing) 0.5f else 1f), fontWeight = FontWeight.SemiBold)
            }
        },
        // [R2D] FAB 直接寫「掃描」，跟說明、空白頁的用詞一致
        fab = {
            ExtendedFloatingActionButton(
                onClick = { nav.navigate("scan") },
                icon = { Icon(PhotoCameraIcon, contentDescription = null) },
                text = { Text("掃描") },
                containerColor = headerColor(),
                contentColor = onHeaderColor(),
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                // [R2D] 篩選膠囊觸控高度 48dp，並顯示張數
                val unrecorded = invoices.count { it.entryId == null }
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("全部 ${invoices.size}", "未記帳 $unrecorded", "已記帳 ${invoices.size - unrecorded}").forEachIndexed { i, s ->
                        Pill(s, selected = filter == i, minTouch = true) { filter = i }
                    }
                }
            }
            // [R3F] 匯入中的進度（篩選列下面）
            if (importing) {
                item {
                    LinearProgressIndicator(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .semantics { contentDescription = "正在匯入發票" },
                    )
                }
            }
            if (shown.isEmpty() && invoicesOrNull != null) {
                item {
                    when (filter) {
                        1 -> EmptyHint("沒有未記帳的發票", "掃到的發票都記好帳了")
                        2 -> EmptyHint("沒有已記帳的發票")
                        // [R3F] 怎麼用的說明只在還沒有發票時出現，不再一直佔著清單上方
                        else -> EmptyHint(
                            "還沒有發票",
                            "按「掃描」掃紙本發票下方左右兩個 QR Code，會自動帶入金額、日期和品項。\n" +
                                "也可以按「匯入」，讀取財政部電子發票平台匯出的消費明細 CSV。",
                        )
                    }
                }
            }
            items(shown, key = { it.number }) { inv ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (inv.entryId != null) nav.navigate(Routes.entry(id = inv.entryId)) else nav.navigate(Routes.entry(invoice = inv.number))
                        }
                        // [R2D] 右邊留給 48dp 的刪除鈕
                        .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(invoiceTitle(inv), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            shortDate(inv.epochDay.toDate()) + "・" + inv.number,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        // [R3F] 金額跟明細列一樣用 AmountText（titleMedium），比店名醒目
                        AmountText(formatMoney(inv.total), MaterialTheme.colorScheme.onSurface, colored = false)
                        Text(
                            if (inv.entryId != null) "已記帳" else "記一筆", // [R3F] 跟掃描結果頁的按鈕用詞一致
                            style = MaterialTheme.typography.labelMedium,
                            color = if (inv.entryId != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                        )
                    }
                    // [R2D] 刪除鈕用 48dp 的 IconButton，跟整列的點擊區分開
                    Spacer(Modifier.width(4.dp))
                    // [R3F] 刪除發票不會改到其他紀錄：直接刪，提示列可以「復原」（發票以號碼為主鍵，原樣插回）
                    IconButton(onClick = {
                        repo.scope.launch {
                            repo.dao.deleteInvoice(inv)
                            UiMessages.showWithAction(
                                "已刪除發票 ${inv.number}",
                                "復原",
                                onAction = { repo.scope.launch { repo.dao.insertInvoice(inv) } },
                                onDismiss = {},
                            )
                        }
                    }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "刪除發票 ${inv.number}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    // [R3F] 選檔前先說明要選哪個檔案
    if (importHelp) {
        ConfirmDialog(
            title = "匯入電子發票",
            text = "請選擇從財政部電子發票整合服務平台匯出的消費明細 CSV 檔。\n已經在清單裡的發票不會重複加入；已經記過帳的發票會標成「已記帳」。",
            confirmLabel = "選擇檔案",
            destructive = false,
            onConfirm = { importCsv.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
            onDismiss = { importHelp = false },
        )
    }
}

@Composable
fun ScanScreen() {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    fun cameraGranted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(cameraGranted()) }
    // 被拒絕且系統不再跳出詢問（「不再詢問」或拒絕兩次）：只能到系統設定開
    var permanentlyDenied by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        permanentlyDenied = !ok && context.findActivity()?.let {
            !ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
        } ?: false
    }
    LaunchedEffect(Unit) { if (!granted) request.launch(Manifest.permission.CAMERA) }
    // 從系統設定開好權限回來時重新檢查
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (cameraGranted()) {
            granted = true
            permanentlyDenied = false
        }
    }
    var left by remember { mutableStateOf<String?>(null) }
    var right by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ParsedInvoice?>(null) }
    // 發票清單裡已有這張（不一定記過帳）
    var existing by remember { mutableStateOf<Invoice?>(null) }
    // 已經記過帳的紀錄 id（以紀錄為準：發票從清單刪掉後再掃也查得到）
    var recordedId by remember { mutableStateOf<Long?>(null) }
    // [R2D] 讀到左側 QR 但解析不出發票資料：清掉重來並提示；提示期間不再接受同一個 QR（同一段文字解析結果一定一樣）
    var failedLeft by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(failedLeft) {
        if (failedLeft != null) {
            delay(PARSE_FAIL_HINT_MS)
            failedLeft = null
        }
    }
    // [R2D] 防連按：「記一筆」「只存發票」處理中停用按鈕
    var busy by remember { mutableStateOf(false) }
    // [R3F] 手電筒：相機綁好之後才知道有沒有閃光燈；開關狀態以相機回報的為準（App 到背景、重掃時相機會關，燈也會熄）
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    DisposableEffect(camera) {
        val live = camera?.cameraInfo?.torchState
        val observer = androidx.lifecycle.Observer<Int> { torchOn = it == TorchState.ON }
        live?.observeForever(observer)
        onDispose {
            live?.removeObserver(observer)
            torchOn = false
        }
    }

    LaunchedEffect(left, right) {
        val l = left ?: return@LaunchedEffect
        if (result != null) return@LaunchedEffect
        // 左側 QR 的品項不完整時先等右側 QR；等待中讀到右側，這段會以新的 right 重跑、立刻完成
        if (right == null && EInvoice.needsRight(l)) delay(RIGHT_QR_WAIT_MS)
        val p = EInvoice.parse(l, right)
        if (p == null) {
            failedLeft = l
            left = null
            right = null
            return@LaunchedEffect
        }
        existing = repo.dao.invoice(p.number)
        recordedId = repo.dao.entryIdByInvoice(p.number)
        result = p
    }

    SubScreen(
        title = "掃描電子發票",
        actions = {
            // [R3F] 光線暗、熱感紙反光時可以開手電筒；只在相機有閃光燈、還在掃描時顯示
            val cam = camera
            if (granted && result == null && cam != null && cam.cameraInfo.hasFlashUnit()) {
                HeaderIcon(if (torchOn) FlashOffIcon else FlashOnIcon, if (torchOn) "關閉手電筒" else "開啟手電筒") {
                    runCatching { cam.cameraControl.enableTorch(!torchOn) }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            if (!granted) {
                if (permanentlyDenied) {
                    EmptyHint("相機權限已關閉", "到系統設定的「權限」開啟相機，回來就能掃描")
                    Button(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                                )
                            }
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) { Text("到設定開啟相機") }
                } else {
                    EmptyHint("需要相機權限", "請允許相機權限才能掃描發票 QR Code")
                    Button(onClick = { request.launch(Manifest.permission.CAMERA) }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("允許相機") }
                }
                return@Column
            }
            // [R2D] 掃描完成後收起相機框，結果區佔滿畫面
            if (result == null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(Color.Black),
                ) {
                    CameraQr(lifecycleOwner, onCamera = { camera = it }) { texts ->
                        texts.forEach { t ->
                            when {
                                EInvoice.isLeft(t) -> if (left == null && t != failedLeft) left = t
                                EInvoice.isRight(t) -> if (right == null) right = t
                            }
                        }
                    }
                    Text(
                        when {
                            left == null && failedLeft != null -> "讀不出發票資料，請再對準一次"
                            left == null -> "對準發票下方左右兩個 QR Code"
                            else -> "已讀到左側 QR，品項需要右側 QR…"
                        },
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(16.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.5f))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            // 讀螢幕軟體在提示改變時會唸出來
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            val r = result
            if (r != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    // [R2D] 總計金額放大；日期與字軌、賣方統編各一行
                    Text("掃描完成", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Text("總計", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatMoney(r.totalCents), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text("${shortDate(r.date)}・${r.number}", style = MaterialTheme.typography.bodyLarge)
                    Text("賣方統編 ${r.sellerId}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    r.items.take(4).forEach { Text("・$it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (r.items.size > 4) {
                        Text("…還有 ${r.items.size - 4} 項", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val expected = left?.let { EInvoice.expectedItemCount(it) }
                    if (expected != null && r.items.size < expected) {
                        Text(
                            "品項只讀到 ${r.items.size}/$expected 項（右側 QR 沒讀到），可以按「重掃」再試",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val recId = recordedId
                    val inList = existing
                    when {
                        recId != null -> Text("這張發票已經記帳了", color = MaterialTheme.colorScheme.error)
                        inList != null -> Text("這張發票已在發票清單中，還沒記帳", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(12.dp))
                    val invoice = Invoice(
                        number = r.number, epochDay = r.date.toEpochDay(), sellerId = r.sellerId,
                        total = r.totalCents, items = r.items.joinToString("\n"), entryId = recId, source = 0,
                    )
                    fun rescan() {
                        left = null
                        right = null
                        result = null
                        existing = null
                        recordedId = null
                        busy = false
                    }
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (recId != null) {
                            // 已記帳：不再提供「記一筆」，避免同一張發票記兩次
                            Button(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    if (inList == null) repo.dao.insertInvoice(invoice) else if (inList.entryId != recId) repo.dao.linkInvoice(r.number, recId)
                                    nav.popBackStack()
                                    nav.navigate(Routes.entry(id = recId))
                                }
                            }) { Text("開啟已記的紀錄") }
                        } else {
                            Button(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    repo.dao.insertInvoice(invoice)
                                    nav.popBackStack()
                                    nav.navigate(Routes.entry(invoice = r.number))
                                }
                            }) { Text("記一筆") }
                        }
                        OutlinedButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                if (inList != null) {
                                    UiMessages.show("已在清單中")
                                } else {
                                    repo.dao.insertInvoice(invoice)
                                    UiMessages.show("已存到發票清單")
                                }
                                rescan()
                            }
                        }) { Text("只存發票、繼續掃") }
                        TextButton(enabled = !busy, onClick = { rescan() }) { Text("重掃") }
                    }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@Composable
private fun CameraQr(
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    onCamera: (Camera?) -> Unit = {}, // [R3F] 綁好的相機（手電筒用）；離開時回傳 null
    onCodes: (List<String>) -> Unit,
) {
    val context = LocalContext.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner: BarcodeScanner = remember {
        BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
    }
    val callback by rememberUpdatedState(onCodes)
    val cameraCallback by rememberUpdatedState(onCamera) // [R3F]
    DisposableEffect(Unit) {
        onDispose {
            cameraCallback(null) // [R3F]
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
            scanner.close()
            executor.shutdown()
        }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val view = PreviewView(ctx)
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { proxy ->
                    val media = proxy.image
                    if (media == null) {
                        proxy.close()
                        return@setAnalyzer
                    }
                    val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
                    scanner.process(image)
                        .addOnSuccessListener { codes ->
                            val texts = codes.mapNotNull { it.rawValue }
                            if (texts.isNotEmpty()) ContextCompat.getMainExecutor(ctx).execute { callback(texts) }
                        }
                        .addOnCompleteListener { proxy.close() }
                }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }.onSuccess { cameraCallback(it) } // [R3F]
            }, ContextCompat.getMainExecutor(ctx))
            view
        },
    )
}

@Suppress("unused")
private val keep = FontWeight.Bold

/** 只讀到左側 QR、品項還不完整時，等右側 QR 的時間 */
private const val RIGHT_QR_WAIT_MS = 2500L

/** [R2D] 左側 QR 解析失敗的提示顯示多久（這段時間內不再接受同一個 QR） */
private const val PARSE_FAIL_HINT_MS = 2500L

/** 發票清單的標題：店名 → 第一個品項（多項時加「等 N 項」）→ 賣方統編 */
private fun invoiceTitle(inv: Invoice): String {
    val names = inv.items.lines()
        .map { it.substringBefore(" x ").substringBefore(" = ").trim() }
        .filter { it.isNotBlank() }
    val fromItems = when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> "${names[0]} 等 ${names.size} 項"
    }
    return inv.sellerName.ifBlank { fromItems }.ifBlank { if (inv.sellerId.isNotBlank()) "統編 ${inv.sellerId}" else "電子發票" }
}
