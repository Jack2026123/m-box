package com.bumptech.glide

import android.content.Context
import ch.qoqa.glide.svg.SvgLibraryGlideModule
import com.bumptech.glide.integration.okhttp3.OkHttpLibraryGlideModule
import io.legado.app.help.glide.LegadoGlideModule
import kotlin.Boolean
import kotlin.Suppress

internal class GeneratedAppGlideModuleImpl(
  @Suppress("UNUSED_PARAMETER")
  context: Context,
) : GeneratedAppGlideModule() {
  private val appGlideModule: LegadoGlideModule
  init {
    appGlideModule = LegadoGlideModule()
  }

  public override fun registerComponents(
    context: Context,
    glide: Glide,
    registry: Registry,
  ) {
    SvgLibraryGlideModule().registerComponents(context, glide, registry)
    OkHttpLibraryGlideModule().registerComponents(context, glide, registry)
    appGlideModule.registerComponents(context, glide, registry)
  }

  public override fun applyOptions(context: Context, builder: GlideBuilder) {
    appGlideModule.applyOptions(context, builder)
  }

  public override fun isManifestParsingEnabled(): Boolean = false
}
