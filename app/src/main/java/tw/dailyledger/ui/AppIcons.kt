package tw.dailyledger.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * 介面用的 Material 圖示（Material Icons baseline 路徑，Apache 2.0）。
 * 專案只引用 material-icons-core，核心包沒有的圖示在這裡用路徑補上；介面框架不用 emoji 當圖示。
 */
internal object IconPaths {
    const val SCHEDULE =
        "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8z" +
            "M12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z"
    const val RECEIPT =
        "M18,17H6v-2h12v2zM18,13H6v-2h12v2zM18,9H6V7h12v2z" +
            "M3,22l1.5,-1.5L6,22l1.5,-1.5L9,22l1.5,-1.5L12,22l1.5,-1.5L15,22l1.5,-1.5L18,22l1.5,-1.5L21,22V2l-1.5,1.5L18,2l-1.5,1.5L15,2l-1.5,1.5L12,2l-1.5,1.5L9,2 7.5,3.5 6,2 4.5,3.5 3,2v20z"
    const val DATA_USAGE =
        "M13,2.05v3.03c3.39,0.49 6,3.39 6,6.92 0,0.9 -0.18,1.75 -0.48,2.54l2.6,1.53c0.56,-1.24 0.88,-2.62 0.88,-4.07 0,-5.18 -3.95,-9.45 -9,-9.95z" +
            "M12,19c-3.87,0 -7,-3.13 -7,-7 0,-3.53 2.61,-6.43 6,-6.92V2.05c-5.06,0.5 -9,4.76 -9,9.95 0,5.52 4.47,10 9.99,10 3.31,0 6.24,-1.61 8.06,-4.09l-2.6,-1.53C16.17,17.98 14.21,19 12,19z"
    const val CREDIT_CARD =
        "M20,4H4c-1.11,0 -1.99,0.89 -1.99,2L2,18c0,1.11 0.89,2 2,2h16c1.11,0 2,-0.89 2,-2V6c0,-1.11 -0.89,-2 -2,-2zM20,18H4v-6h16v6zM20,8H4V6h16v2z"
    const val BOOK =
        "M18,2H6c-1.1,0 -2,0.9 -2,2v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM6,4h5v8l-2.5,-1.5L6,12V4z"
    const val CATEGORY =
        "M12,2l-5.5,9h11z" +
            "M17.5,17.5m-4.5,0a4.5,4.5 0,1 1,9 0a4.5,4.5 0,1 1,-9 0" +
            "M3,13.5h8v8H3z"
    const val LABEL =
        "M17.63,5.84C17.27,5.33 16.67,5 16,5L5,5.01C3.9,5.01 3,5.9 3,7v10c0,1.1 0.9,1.99 2,1.99L16,19c0.67,0 1.27,-0.33 1.63,-0.84L22,12l-4.37,-6.16z"
    const val PALETTE =
        "M12,3c-4.97,0 -9,4.03 -9,9s4.03,9 9,9c0.83,0 1.5,-0.67 1.5,-1.5 0,-0.39 -0.15,-0.74 -0.39,-1.01 -0.23,-0.26 -0.38,-0.61 -0.38,-0.99 0,-0.83 0.67,-1.5 1.5,-1.5H16c2.76,0 5,-2.24 5,-5 0,-4.42 -4.03,-8 -9,-8z" +
            "M6.5,12c-0.83,0 -1.5,-0.67 -1.5,-1.5S5.67,9 6.5,9 8,9.67 8,10.5 7.33,12 6.5,12z" +
            "M9.5,8C8.67,8 8,7.33 8,6.5S8.67,5 9.5,5s1.5,0.67 1.5,1.5S10.33,8 9.5,8z" +
            "M14.5,8c-0.83,0 -1.5,-0.67 -1.5,-1.5S13.67,5 14.5,5s1.5,0.67 1.5,1.5S15.33,8 14.5,8z" +
            "M17.5,12c-0.83,0 -1.5,-0.67 -1.5,-1.5S16.67,9 17.5,9s1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5z"
    const val TRENDING_UP =
        "M16,6l2.29,2.29 -4.88,4.88 -4,-4L2,16.59 3.41,18l6,-6 4,4 6.3,-6.29L22,12V6z"
    const val SAVE =
        "M17,3H5c-1.11,0 -2,0.9 -2,2v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2V7l-4,-4zM12,19c-1.66,0 -3,-1.34 -3,-3s1.34,-3 3,-3 3,1.34 3,3 -1.34,3 -3,3zM15,9H5V5h10v4z"
    const val ARCHIVE =
        "M20.54,5.23l-1.39,-1.68C18.88,3.21 18.47,3 18,3H6c-0.47,0 -0.88,0.21 -1.16,0.55L3.46,5.23C3.17,5.57 3,6.02 3,6.5V19c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V6.5c0,-0.48 -0.17,-0.93 -0.46,-1.27z" +
            "M12,17.5L6.5,12H10v-2h4v2h3.5L12,17.5zM5.12,5l0.81,-1h12l0.94,1H5.12z"
    const val PHOTO_CAMERA =
        "M12,12m-3.2,0a3.2,3.2 0,1 1,6.4 0a3.2,3.2 0,1 1,-6.4 0" +
            "M9,2L7.17,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2h-3.17L15,2H9z" +
            "M12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5z"
    const val STAR_BORDER =
        "M22,9.24l-7.19,-0.62L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21 12,17.27 18.18,21l-1.63,-7.03L22,9.24z" +
            "M12,15.4l-3.76,2.27 1,-4.28 -3.32,-2.88 4.38,-0.38L12,6.1l1.71,4.04 4.38,0.38 -3.32,2.88 1,4.28L12,15.4z"
    const val SWAP_VERT =
        "M16,17.01V10h-2v7.01h-3L15,21l4,-3.99h-3zM9,3L5,6.99h3V14h2V6.99h3L9,3z"

    const val DESCRIPTION =
        "M14,2H6c-1.1,0 -1.99,0.9 -1.99,2L4,20c0,1.1 0.89,2 1.99,2H18c1.1,0 2,-0.9 2,-2V8l-6,-6zM16,18H8v-2h8v2zM16,14H8v-2h8v2zM13,9V3.5L18.5,9H13z"

    const val BACKSPACE =
        "M22,3H7c-0.69,0 -1.23,0.35 -1.59,0.88L0,12l5.41,8.11c0.36,0.53 0.9,0.89 1.59,0.89h15c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2z" +
            "M19,15.59L17.59,17 14,13.41 10.41,17 9,15.59 12.59,12 9,8.41 10.41,7 14,10.59 17.59,7 19,8.41 15.41,12 19,15.59z"

    // [R2D] 排序對話框的拖曳把手（Material drag_indicator）
    const val DRAG_INDICATOR =
        "M11,18c0,1.1 -0.9,2 -2,2s-2,-0.9 -2,-2 0.9,-2 2,-2 2,0.9 2,2z" +
            "M9,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z" +
            "M9,4c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z" +
            "M15,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2z" +
            "M15,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z" +
            "M15,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z"

    // [R3F] 掃描發票的手電筒開關（Material flash_on / flash_off）
    const val FLASH_ON = "M7,2v11h3v9l7,-12h-4l4,-8z"
    const val FLASH_OFF =
        "M3.27,3L2,4.27l5,5V13h3v9l3.58,-6.14L17.73,20 19,18.73 3.27,3z" +
            "M17,10h-4l4,-8H7v2.18l8.46,8.46L17,10z"

    val all = listOf(BACKSPACE, DESCRIPTION, SCHEDULE, RECEIPT, DATA_USAGE, CREDIT_CARD, BOOK, CATEGORY, LABEL, PALETTE, TRENDING_UP, SAVE, ARCHIVE, PHOTO_CAMERA, STAR_BORDER, SWAP_VERT, DRAG_INDICATOR /* [R2D] */, FLASH_ON, FLASH_OFF /* [R3F] */, VISIBILITY_OFF /* [R3D] */)

    // [R3D] 帳戶「不計入資產」開關（Material visibility_off）
    const val VISIBILITY_OFF =
        "M12,7c2.76,0 5,2.24 5,5 0,0.65 -0.13,1.26 -0.36,1.83l2.92,2.92c1.51,-1.26 2.7,-2.89 3.43,-4.75 -1.73,-4.39 -6,-7.5 -11,-7.5 " +
            "-1.4,0 -2.74,0.25 -3.98,0.7l2.16,2.16C10.74,7.13 11.35,7 12,7z" +
            "M2,4.27l2.28,2.28 0.46,0.46C3.08,8.3 1.78,10.02 1,12c1.73,4.39 6,7.5 11,7.5 1.55,0 3.03,-0.3 4.38,-0.84l0.42,0.42L19.73,22 21,20.73 3.27,3 2,4.27z" +
            "M7.53,9.8l1.55,1.55c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.66 1.34,3 3,3 0.22,0 0.44,-0.03 0.65,-0.08l1.55,1.55" +
            "c-0.67,0.33 -1.41,0.53 -2.2,0.53 -2.76,0 -5,-2.24 -5,-5 0,-0.79 0.2,-1.53 0.53,-2.2z" +
            "M11.84,9.02l3.15,3.15 0.02,-0.16c0,-1.66 -1.34,-3 -3,-3l-0.17,0.01z"
}

private fun pathIcon(name: String, path: String): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

val ScheduleIcon: ImageVector by lazy { pathIcon("Schedule", IconPaths.SCHEDULE) }
val ReceiptIcon: ImageVector by lazy { pathIcon("Receipt", IconPaths.RECEIPT) }
val DataUsageIcon: ImageVector by lazy { pathIcon("DataUsage", IconPaths.DATA_USAGE) }
val CreditCardIcon: ImageVector by lazy { pathIcon("CreditCard", IconPaths.CREDIT_CARD) }
val BookIcon: ImageVector by lazy { pathIcon("Book", IconPaths.BOOK) }
val CategoryIcon: ImageVector by lazy { pathIcon("Category", IconPaths.CATEGORY) }
val LabelIcon: ImageVector by lazy { pathIcon("Label", IconPaths.LABEL) }
val PaletteIcon: ImageVector by lazy { pathIcon("Palette", IconPaths.PALETTE) }
val TrendingUpIcon: ImageVector by lazy { pathIcon("TrendingUp", IconPaths.TRENDING_UP) }
val SaveIcon: ImageVector by lazy { pathIcon("Save", IconPaths.SAVE) }
val ArchiveIcon: ImageVector by lazy { pathIcon("Archive", IconPaths.ARCHIVE) }
val PhotoCameraIcon: ImageVector by lazy { pathIcon("PhotoCamera", IconPaths.PHOTO_CAMERA) }
val StarBorderIcon: ImageVector by lazy { pathIcon("StarBorder", IconPaths.STAR_BORDER) }
val SwapVertIcon: ImageVector by lazy { pathIcon("SwapVert", IconPaths.SWAP_VERT) }
val DescriptionIcon: ImageVector by lazy { pathIcon("Description", IconPaths.DESCRIPTION) }
val BackspaceIcon: ImageVector by lazy { pathIcon("Backspace", IconPaths.BACKSPACE) }

// [R2D]
val DragIndicatorIcon: ImageVector by lazy { pathIcon("DragIndicator", IconPaths.DRAG_INDICATOR) }

// [R3F]
val FlashOnIcon: ImageVector by lazy { pathIcon("FlashOn", IconPaths.FLASH_ON) }
val FlashOffIcon: ImageVector by lazy { pathIcon("FlashOff", IconPaths.FLASH_OFF) }

// [R3D]
val VisibilityOffIcon: ImageVector by lazy { pathIcon("VisibilityOff", IconPaths.VISIBILITY_OFF) }
