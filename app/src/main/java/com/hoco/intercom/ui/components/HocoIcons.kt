package com.hoco.intercom.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object HocoIcons {
    val Mic: ImageVector by lazy {
        ImageVector.Builder("HocoMic", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = SolidColor(Color.White),
                pathFillType = PathFillType.NonZero
            ) {
                moveTo(12f, 3f)
                curveTo(10.34f, 3f, 9f, 4.34f, 9f, 6f)
                verticalLineTo(12f)
                curveTo(9f, 13.66f, 10.34f, 15f, 12f, 15f)
                curveTo(13.66f, 15f, 15f, 13.66f, 15f, 12f)
                verticalLineTo(6f)
                curveTo(15f, 4.34f, 13.66f, 3f, 12f, 3f)
                close()
            }
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.5f, 11.5f)
                curveTo(5.5f, 15.09f, 8.41f, 18f, 12f, 18f)
                curveTo(15.59f, 18f, 18.5f, 15.09f, 18.5f, 11.5f)
                moveTo(12f, 18f)
                verticalLineTo(21f)
                moveTo(9f, 21f)
                horizontalLineTo(15f)
            }
        }.build()
    }

    val Headphones: ImageVector by lazy {
        ImageVector.Builder("HocoHeadphones", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 15f)
                verticalLineTo(12f)
                curveTo(4f, 7.58f, 7.58f, 4f, 12f, 4f)
                curveTo(16.42f, 4f, 20f, 7.58f, 20f, 12f)
                verticalLineTo(15f)
                moveTo(4f, 14f)
                horizontalLineTo(6f)
                curveTo(7.1f, 14f, 8f, 14.9f, 8f, 16f)
                verticalLineTo(18f)
                curveTo(8f, 19.1f, 7.1f, 20f, 6f, 20f)
                horizontalLineTo(5.5f)
                curveTo(4.67f, 20f, 4f, 19.33f, 4f, 18.5f)
                close()
                moveTo(20f, 14f)
                horizontalLineTo(18f)
                curveTo(16.9f, 14f, 16f, 14.9f, 16f, 16f)
                verticalLineTo(18f)
                curveTo(16f, 19.1f, 16.9f, 20f, 18f, 20f)
                horizontalLineTo(18.5f)
                curveTo(19.33f, 20f, 20f, 19.33f, 20f, 18.5f)
                close()
            }
        }.build()
    }

    val Bluetooth: ImageVector by lazy {
        ImageVector.Builder("HocoBluetooth", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 7f)
                lineTo(17f, 17f)
                lineTo(12f, 21f)
                verticalLineTo(3f)
                lineTo(17f, 7f)
                lineTo(7f, 17f)
            }
        }.build()
    }

    val Speaker: ImageVector by lazy {
        ImageVector.Builder("HocoSpeaker", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(11f, 5f)
                lineTo(6f, 9f)
                horizontalLineTo(3f)
                verticalLineTo(15f)
                horizontalLineTo(6f)
                lineTo(11f, 19f)
                close()
                moveTo(15.5f, 8.5f)
                curveTo(17f, 10f, 17f, 14f, 15.5f, 15.5f)
                moveTo(18.5f, 6f)
                curveTo(21.5f, 9f, 21.5f, 15f, 18.5f, 18f)
            }
        }.build()
    }

    val WifiHost: ImageVector by lazy {
        ImageVector.Builder("HocoWifiHost", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.6f, 18.4f)
                curveTo(2.1f, 14.9f, 2.1f, 9.1f, 5.6f, 5.6f)
                moveTo(18.4f, 5.6f)
                curveTo(21.9f, 9.1f, 21.9f, 14.9f, 18.4f, 18.4f)
                moveTo(8.8f, 15.2f)
                curveTo(7f, 13.4f, 7f, 10.6f, 8.8f, 8.8f)
                moveTo(15.2f, 8.8f)
                curveTo(17f, 10.6f, 17f, 13.4f, 15.2f, 15.2f)
            }
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 10.2f)
                curveTo(13f, 10.2f, 13.8f, 11f, 13.8f, 12f)
                curveTo(13.8f, 13f, 13f, 13.8f, 12f, 13.8f)
                curveTo(11f, 13.8f, 10.2f, 13f, 10.2f, 12f)
                curveTo(10.2f, 11f, 11f, 10.2f, 12f, 10.2f)
                close()
            }
        }.build()
    }

    val WifiJoin: ImageVector by lazy {
        ImageVector.Builder("HocoWifiJoin", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3f, 9f)
                curveTo(8f, 4.5f, 16f, 4.5f, 21f, 9f)
                moveTo(6.5f, 12.8f)
                curveTo(9.6f, 9.9f, 14.4f, 9.9f, 17.5f, 12.8f)
                moveTo(9.8f, 16.4f)
                curveTo(11f, 15.3f, 13f, 15.3f, 14.2f, 16.4f)
            }
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 18.2f)
                curveTo(12.8f, 18.2f, 13.4f, 18.8f, 13.4f, 19.6f)
                curveTo(13.4f, 20.4f, 12.8f, 21f, 12f, 21f)
                curveTo(11.2f, 21f, 10.6f, 20.4f, 10.6f, 19.6f)
                curveTo(10.6f, 18.8f, 11.2f, 18.2f, 12f, 18.2f)
                close()
            }
        }.build()
    }

    val NoiseFilter: ImageVector by lazy {
        ImageVector.Builder("HocoNoiseFilter", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(4f, 10f); verticalLineTo(14f)
                moveTo(8f, 6f); verticalLineTo(18f)
                moveTo(12f, 9f); verticalLineTo(15f)
                moveTo(16f, 4f); verticalLineTo(20f)
                moveTo(20f, 9f); verticalLineTo(15f)
            }
        }.build()
    }

    val Copy: ImageVector by lazy {
        ImageVector.Builder("HocoCopy", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9f, 9f)
                horizontalLineTo(19f)
                verticalLineTo(20f)
                horizontalLineTo(9f)
                close()
                moveTo(5f, 15f)
                verticalLineTo(4f)
                horizontalLineTo(15f)
            }
        }.build()
    }

    val Back: ImageVector by lazy {
        ImageVector.Builder("HocoBack", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(15f, 5f)
                lineTo(8f, 12f)
                lineTo(15f, 19f)
            }
        }.build()
    }

    val Close: ImageVector by lazy {
        ImageVector.Builder("HocoClose", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(6f, 6f); lineTo(18f, 18f)
                moveTo(18f, 6f); lineTo(6f, 18f)
            }
        }.build()
    }

    val Lock: ImageVector by lazy {
        ImageVector.Builder("HocoLock", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 11f)
                verticalLineTo(8f)
                curveTo(7f, 5.24f, 9.24f, 3f, 12f, 3f)
                curveTo(14.76f, 3f, 17f, 5.24f, 17f, 8f)
                verticalLineTo(11f)
                moveTo(6f, 11f)
                horizontalLineTo(18f)
                curveTo(19.1f, 11f, 20f, 11.9f, 20f, 13f)
                verticalLineTo(19f)
                curveTo(20f, 20.1f, 19.1f, 21f, 18f, 21f)
                horizontalLineTo(6f)
                curveTo(4.9f, 21f, 4f, 20.1f, 4f, 19f)
                verticalLineTo(13f)
                curveTo(4f, 11.9f, 4.9f, 11f, 6f, 11f)
                close()
            }
        }.build()
    }

    val Chat: ImageVector by lazy {
        ImageVector.Builder("HocoChat", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 5f)
                horizontalLineTo(19f)
                curveTo(20.1f, 5f, 21f, 5.9f, 21f, 7f)
                verticalLineTo(15f)
                curveTo(21f, 16.1f, 20.1f, 17f, 19f, 17f)
                horizontalLineTo(9f)
                lineTo(4f, 20f)
                verticalLineTo(7f)
                curveTo(4f, 5.9f, 4.9f, 5f, 5f, 5f)
                close()
            }
        }.build()
    }

    val ChevronRight: ImageVector by lazy {
        ImageVector.Builder("HocoChevronRight", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9f, 5f)
                lineTo(16f, 12f)
                lineTo(9f, 19f)
            }
        }.build()
    }

    val ChevronDown: ImageVector by lazy {
        ImageVector.Builder("HocoChevronDown", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 9f)
                lineTo(12f, 16f)
                lineTo(19f, 9f)
            }
        }.build()
    }

    val Send: ImageVector by lazy {
        ImageVector.Builder("HocoSend", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(21f, 3f)
                lineTo(10f, 14f)
                moveTo(21f, 3f)
                lineTo(14f, 21f)
                lineTo(10f, 14f)
                lineTo(3f, 10f)
                close()
            }
        }.build()
    }
}
