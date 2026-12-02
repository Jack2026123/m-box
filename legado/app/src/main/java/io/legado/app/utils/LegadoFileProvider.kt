package io.legado.app.utils

import androidx.core.content.FileProvider

/**
 * 并入 avbox 后，壳子自己也声明了 androidx.core.content.FileProvider。
 * 清单合并以 android:name 作为元素标识，两个同名 provider 会互相覆盖/冲突，
 * 因此这里给 legado 的 FileProvider 单独一个子类，两者互不干扰。
 * authority 仍沿用 AppConst.authority（= BuildConfig.APPLICATION_ID + ".fileProvider"）。
 */
class LegadoFileProvider : FileProvider()
