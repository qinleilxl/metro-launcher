package com.metrostart.launcher

import java.util.Locale

internal enum class DeviceFamily(private val source: String) {
    NUBIA("努比亚"), ZTE("中兴"), REDMAGIC("红魔"),
    XIAOMI("小米"), VIVO("vivo"), OPPO("OPPO"), ONEPLUS("一加"), REALME("真我"),
    HONOR("荣耀"), HUAWEI("华为"), SAMSUNG("三星"), GOOGLE("Google"), OTHER("Android");
    val title get() = tr(source)
    val zteFamily get() = this == NUBIA || this == ZTE || this == REDMAGIC

    companion object {
        fun detect(manufacturer: String, brand: String): DeviceFamily {
            // For sub-brands the retail brand is usually more specific than the manufacturer.
            for (value in listOf(brand, manufacturer)) {
                when (value.trim().lowercase(Locale.ROOT)) {
                    "nubia", "nubia technology co., ltd.", "nubia technology co.,ltd." -> return NUBIA
                    "zte", "zte corporation" -> return ZTE
                    "redmagic", "red magic", "red_magic", "red-magic" -> return REDMAGIC
                    "xiaomi", "redmi", "poco" -> return XIAOMI
                    "vivo", "iqoo" -> return VIVO
                    "oppo" -> return OPPO
                    "oneplus" -> return ONEPLUS
                    "realme" -> return REALME
                    "honor" -> return HONOR
                    "huawei" -> return HUAWEI
                    "samsung" -> return SAMSUNG
                    "google" -> return GOOGLE
                }
            }
            return OTHER
        }
    }
}

internal enum class SystemNavigation {
    BUTTONS, GESTURES, UNKNOWN;

    companion object {
        fun read(values: Pair<Int, Int>?) = when {
            values == BarTransaction.BUTTONS -> BUTTONS
            values?.second == 2 && values.first in 0..1 -> GESTURES
            else -> UNKNOWN
        }
    }
}

internal enum class XiaomiStep {
    MANAGED, RESTORE_BUTTONS, SELECT_HOME, SYSTEM_SETTINGS, SYSTEM_SELECTED, OFFER_COMPATIBILITY;

    companion object {
        fun next(home: HomeStatus, mode: SystemNavigation, attempted: Boolean, pending: Boolean) = when {
            pending -> MANAGED
            !home.selected && attempted && mode != SystemNavigation.BUTTONS -> RESTORE_BUTTONS
            !home.selected -> SELECT_HOME
            mode == SystemNavigation.GESTURES -> SYSTEM_SELECTED
            attempted -> OFFER_COMPATIBILITY
            else -> SYSTEM_SETTINGS
        }
    }
}
