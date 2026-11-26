package com.termux.gui.protocol.json.v0

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spannable
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.StrikethroughSpan
import android.text.style.UnderlineSpan
import android.webkit.WebView
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.CookieManager
import android.widget.*
import androidx.core.view.setPadding
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.tabs.TabLayout
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonPrimitive
import com.termux.gui.*
import com.termux.gui.protocol.shared.v0.BitmapCache
import com.termux.gui.protocol.shared.v0.DataClasses
import com.termux.gui.protocol.shared.v0.ElectronBridge
import com.termux.gui.protocol.shared.v0.GUIWebViewClient
import com.termux.gui.protocol.shared.v0.WebViewDevTools
import com.termux.gui.protocol.shared.v0.RecyclerListAdapter
import com.termux.gui.protocol.shared.v0.V0Shared
import com.termux.gui.protocol.shared.v0.ViewAnimation
import com.termux.gui.protocol.shared.v0.ViewStyle
import com.termux.gui.views.HardwareBitmapSurfaceView
import com.termux.gui.views.HardwareBufferSurfaceView
import java.io.DataOutputStream
import java.util.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Executor


class HandleView {
    private class SyntaxColorSpan(private val color: Int) : CharacterStyle() {
        override fun updateDrawState(textPaint: TextPaint) {
            textPaint.color = color
        }
    }

    companion object {
        private fun desktopUserAgent(userAgent: String): String {
            return Regex("\\(Linux; Android [^)]*\\)")
                .replace(userAgent, "(Windows NT 10.0; Win64; x64)")
                .replace(" Mobile ", " ")
        }

        @SuppressLint("WebViewApiAvailability")
        fun handleView(m: ConnectionHandler.Message, activities: MutableMap<Int, DataClasses.ActivityState>, overlays: MutableMap<Int, DataClasses.Overlay>,
                       rand: Random, out: DataOutputStream, app: Context,
                       eventQueue: LinkedBlockingQueue<ConnectionHandler.Event>) : Boolean {
            operator fun Regex.contains(text: String?): Boolean = if (text == null) false else this.matches(text)
            when (m.method) {
                "getWebViewDevToolsUrl" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val activity = activities[aid]
                    var pageUrl: String? = null
                    if (activity != null && id != null) {
                        V0Shared.runOnUIThreadActivityStartedBlocking(activity) { startedActivity ->
                            startedActivity.findViewReimplemented<WebView>(id)?.let { webView ->
                                WebViewDevTools.enable(id)
                                pageUrl = webView.url
                            }
                        }
                    }
                    val frontendUrl = try {
                        pageUrl?.let { WebViewDevTools.frontendUrl(id!!, it) }
                    } catch (error: Exception) {
                        if (activity != null && id != null) {
                            V0Shared.runOnUIThreadActivityStartedBlocking(activity) {
                                WebViewDevTools.release(id)
                            }
                        }
                        throw error
                    }
                    Util.sendMessage(out, ConnectionHandler.gson.toJson(frontendUrl))
                    return true
                }
                "getDefaultWebViewUserAgent" -> {
                    var userAgent = WebSettings.getDefaultUserAgent(app)
                    if (m.params?.get("desktopMode")?.asBoolean == true) {
                        userAgent = desktopUserAgent(userAgent)
                    }
                    Util.sendMessage(out, ConnectionHandler.gson.toJson(userAgent))
                    return true
                }
                "closeWebViewDevTools" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val activity = activities[aid]
                    if (activity != null && id != null) {
                        V0Shared.runOnUIThreadActivityStartedBlocking(activity) {
                            WebViewDevTools.release(id)
                        }
                    }
                    return true
                }
                "setSurfaceFrameTransform" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val stretch = m.params?.get("stretch")?.asBoolean ?: false
                    val flipVertical = m.params?.get("flipVertical")?.asBoolean ?: false
                    val activity = activities[aid]
                    if (activity != null && id != null) {
                        V0Shared.runOnUIThreadActivityStarted(activity) {
                            val view = it.findViewReimplemented<HardwareBufferSurfaceView>(id)
                            view?.let { surface ->
                                synchronized(surface.RENDER_LOCK) {
                                    surface.stretchBufferToView = stretch
                                    surface.flipBufferVertically = flipVertical
                                }
                            }
                        }
                    }
                    return true
                }
                "clearSurfaceFrame" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val activity = activities[aid]
                    if (activity != null && id != null) {
                        V0Shared.runOnUIThreadActivityStartedBlocking(activity) {
                            it.findViewReimplemented<HardwareBitmapSurfaceView>(id)?.clearFrame()
                        }
                    }
                    return true
                }
                in Regex("create.*|registerReusableObject") -> {
                    if (m.params != null) {
                        Create.handleCreateMessage(m, activities, overlays, rand, out, app, eventQueue)
                    }
                    return true
                }
                "showCursor" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val show = m.params?.get("show")?.asBoolean ?: true
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (a != null && id != null) {
                        V0Shared.runOnUIThreadActivityStarted(a) {
                            it.findViewReimplemented<EditText>(id)?.isCursorVisible = show
                        }
                    }
                    if (o != null && id != null) {
                        Util.runOnUIThreadBlocking {
                            o.root.findViewReimplemented<EditText>(id)?.isCursorVisible = show
                        }
                    }
                    return true
                }
                "deleteView" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (a != null && id != null) {
                        V0Shared.runOnUIThreadActivityStarted(a) {
                            val view = it.findViewReimplemented<View>(id)
                            if (view != null) {
                                ViewAnimation.cancelTree(aid!!, view)
                                Util.removeViewRecursive(view, it.usedIds)
                            }
                        }
                    }
                    if (o != null && id != null) {
                        Util.runOnUIThreadBlocking {
                            o.root.findViewReimplemented<View>(id)?.let { view ->
                                ViewAnimation.cancelTree(aid!!, view)
                            }
                            Util.removeViewRecursive(o.root.findViewReimplemented(id), o.usedIds)
                        }
                    }
                    return true
                }
                "deleteChildren" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (a != null && id != null) {
                        V0Shared.runOnUIThreadActivityStarted(a) {
                            val v = it.findViewReimplemented<ViewGroup>(id)
                            if (v != null) {
                                while (v.childCount > 0) {
                                    ViewAnimation.cancelTree(aid!!, v.getChildAt(0))
                                    Util.removeViewRecursive(v.getChildAt(0), it.usedIds)
                                }
                            }
                        }
                    }
                    if (o != null && id != null) {
                        Util.runOnUIThreadBlocking {
                            val v = o.root.findViewReimplemented<ViewGroup>(id)
                            if (v != null) {
                                while (v.childCount > 0) {
                                    ViewAnimation.cancelTree(aid!!, v.getChildAt(0))
                                    Util.removeViewRecursive(v.getChildAt(0), o.usedIds)
                                }
                            }
                        }
                    }
                    return true
                }
                "setTextSize" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val size = m.params?.get("size")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && size != null && size > 0) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    val tv = it.findViewReimplemented<TextView>(id)
                                    tv?.setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<TextView>(id)?.setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
                                }
                            }
                        }
                    }
                    return true
                }
                "setImage" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val a = activities[aid]
                    val id = m.params?.get("id")?.asInt
                    val img = m.params?.get("img")?.asString
                    val o = overlays[aid]
                    if (img != null && id != null && (a != null || o != null)) {
                        val bin = Base64.decode(img, Base64.DEFAULT)
                        val bitmap = BitmapCache.decode(bin)
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                it.findViewReimplemented<ImageView>(id)?.setImageBitmap(bitmap)
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                o.root.findViewReimplemented<ImageView>(id)?.setImageBitmap(bitmap)
                            }
                        }
                    }
                    return true
                }
                "setImageScaleType" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val scaleType = m.params?.get("scaleType")?.asString
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (id != null && scaleType != null) {
                        fun apply(view: ImageView?) {
                            view?.scaleType = when (scaleType) {
                                "fit_xy" -> ImageView.ScaleType.FIT_XY
                                "fit_center" -> ImageView.ScaleType.FIT_CENTER
                                else -> return
                            }
                        }
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                apply(it.findViewReimplemented<ImageView>(id))
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                apply(o.root.findViewReimplemented<ImageView>(id))
                            }
                        }
                    }
                    return true
                }
                "setLayoutDirection" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val direction = m.params?.get("direction")?.asString
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (id != null && direction != null) {
                        fun apply(view: View?) {
                            view?.layoutDirection = when (direction) {
                                "ltr" -> View.LAYOUT_DIRECTION_LTR
                                "rtl" -> View.LAYOUT_DIRECTION_RTL
                                "inherit" -> View.LAYOUT_DIRECTION_INHERIT
                                else -> return
                            }
                        }
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                apply(it.findViewReimplemented<View>(id))
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                apply(o.root.findViewReimplemented<View>(id))
                            }
                        }
                    }
                    return true
                }
                "setMargin" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val margin = m.params?.get("margin")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && margin != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    val mar = Util.toPX(it, margin)
                                    val v = it.findViewReimplemented<View>(id)
                                    val p = v?.layoutParams as? ViewGroup.MarginLayoutParams
                                    when (m.params?.get("dir")?.asString) {
                                        "top" -> p?.topMargin = mar
                                        "bottom" -> p?.bottomMargin = mar
                                        "left" -> p?.marginStart = mar
                                        "right" -> p?.marginEnd = mar
                                        else -> p?.setMargins(mar, mar, mar, mar)
                                    }
                                    v?.layoutParams = p
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    val mar = Util.toPX(app, margin)
                                    val v = o.root.findViewReimplemented<View>(id)
                                    val p = v?.layoutParams as? ViewGroup.MarginLayoutParams
                                    when (m.params?.get("dir")?.asString) {
                                        "top" -> p?.topMargin = mar
                                        "bottom" -> p?.bottomMargin = mar
                                        "left" -> p?.marginStart = mar
                                        "right" -> p?.marginEnd = mar
                                        else -> p?.setMargins(mar, mar, mar, mar)
                                    }
                                    v?.layoutParams = p
                                }
                            }
                        }
                    }
                    return true
                }
                "setLayoutGravity" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val alignment = m.params?.get("align")?.asString
                    val a = activities[aid]
                    val o = overlays[aid]
                    val gravity = when (alignment) {
                        "center" -> Gravity.CENTER
                        "start" -> Gravity.START or Gravity.CENTER_VERTICAL
                        "end" -> Gravity.END or Gravity.CENTER_VERTICAL
                        "top" -> Gravity.TOP
                        "bottom" -> Gravity.BOTTOM
                        "center_vertical" -> Gravity.CENTER_VERTICAL
                        "center_horizontal" -> Gravity.CENTER_HORIZONTAL
                        "fill" -> Gravity.FILL
                        else -> null
                    }
                    if (id != null && gravity != null) {
                        fun apply(view: View?) {
                            val params = view?.layoutParams
                            when (params) {
                                is LinearLayout.LayoutParams -> params.gravity = gravity
                                is FrameLayout.LayoutParams -> params.gravity = gravity
                            }
                            if (view != null && params != null) view.layoutParams = params
                        }
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                apply(it.findViewReimplemented<View>(id))
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                apply(o.root.findViewReimplemented<View>(id))
                            }
                        }
                    }
                    return true
                }
                "setPadding" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val padding = m.params?.get("padding")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && padding != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    val px = Util.toPX(it, padding)
                                    val v = it.findViewReimplemented<View>(id)
                                    if (v != null) {
                                        when (m.params?.get("dir")?.asString) {
                                            "top" -> v.setPadding(v.paddingLeft, px, v.paddingRight, v.paddingBottom)
                                            "bottom" -> v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, px)
                                            "left" -> v.setPadding(px, v.paddingTop, v.paddingRight, v.paddingBottom)
                                            "right" -> v.setPadding(v.paddingLeft, v.paddingTop, px, v.paddingBottom)
                                            else -> v.setPadding(px)
                                        }
                                    }
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    val px = Util.toPX(app, padding)
                                    val v = o.root.findViewReimplemented<View>(id)
                                    if (v != null) {
                                        when (m.params?.get("dir")?.asString) {
                                            "top" -> v.setPadding(v.paddingLeft, px, v.paddingRight, v.paddingBottom)
                                            "bottom" -> v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, px)
                                            "left" -> v.setPadding(px, v.paddingTop, v.paddingRight, v.paddingBottom)
                                            "right" -> v.setPadding(v.paddingLeft, v.paddingTop, px, v.paddingBottom)
                                            else -> v.setPadding(px)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    return true
                }
                "setLinearLayoutParams" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val a = activities[aid]
                    val id = m.params?.get("id")?.asInt
                    var weight = m.params?.get("weight")
                    if (weight is JsonNull)
                        weight = null
                    val o = overlays[aid]
                    var position = m.params?.get("position")
                    if (position is JsonNull)
                        position = null
                    if (id != null && (weight != null || position != null)) {
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                val v = it.findViewReimplemented<View>(id)
                                val p = v?.layoutParams as? LinearLayout.LayoutParams
                                if (p != null) {
                                    if (weight != null) {
                                        p.weight = weight.asInt.toFloat()
                                    }
                                    v.layoutParams = p
                                    if (position != null) {
                                        val parent = v.parent as? LinearLayout
                                        parent?.removeView(v)
                                        parent?.addView(v, position.asInt)
                                    }
                                }
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                val v = o.root.findViewReimplemented<View>(id)
                                val p = v?.layoutParams as? LinearLayout.LayoutParams
                                if (p != null) {
                                    if (weight != null) {
                                        p.weight = weight.asInt.toFloat()
                                    }
                                    v.layoutParams = p
                                    if (position != null) {
                                        val parent = v.parent as? LinearLayout
                                        parent?.removeView(v)
                                        parent?.addView(v, position.asInt)
                                    }
                                }
                            }
                        }
                    }
                    return true
                }
                "setGridLayoutParams" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val a = activities[aid]
                    val id = m.params?.get("id")?.asInt
                    val row = m.params?.get("row")?.asInt
                    val col = m.params?.get("col")?.asInt
                    val rowsize = m.params?.get("rowsize")?.asInt
                    val colsize = m.params?.get("colsize")?.asInt
                    val alignmentrow = m.params?.get("alignmentrow")?.asString
                    val alignmentcol = m.params?.get("alignmentcol")?.asString
                    val align: Map<String, GridLayout.Alignment> = mapOf("top" to GridLayout.TOP, "bottom" to GridLayout.BOTTOM, "left" to GridLayout.LEFT, "right" to GridLayout.RIGHT, "center" to GridLayout.CENTER, "baseline" to GridLayout.BASELINE, "fill" to GridLayout.FILL)
                    val o = overlays[aid]
                    if (id != null && row != null && col != null && rowsize != null && colsize != null) {
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                val v = it.findViewReimplemented<View>(id)
                                val p = v?.layoutParams as? GridLayout.LayoutParams
                                if (p != null) {
                                    p.rowSpec = GridLayout.spec(row, rowsize, align[alignmentrow] ?: GridLayout.CENTER)
                                    p.columnSpec = GridLayout.spec(col, colsize, align[alignmentcol] ?: GridLayout.CENTER)
                                }
                                v?.layoutParams = p
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                val v = o.root.findViewReimplemented<View>(id)
                                val p = v?.layoutParams as? GridLayout.LayoutParams
                                if (p != null) {
                                    p.rowSpec = GridLayout.spec(row, rowsize, align[alignmentrow] ?: GridLayout.CENTER)
                                    p.columnSpec = GridLayout.spec(col, colsize, align[alignmentcol] ?: GridLayout.CENTER)
                                }
                                v?.layoutParams = p
                            }
                        }
                    }
                    return true
                }
                "setViewLocation" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val a = activities[aid]
                    val id = m.params?.get("id")?.asInt
                    val x = m.params?.get("x")?.asInt
                    val y = m.params?.get("y")?.asInt
                    val dp = m.params?.get("dp")?.asBoolean
                    val top = m.params?.get("top")?.asBoolean
                    val o = overlays[aid]
                    if (id != null) {
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                val v = it.findViewReimplemented<View>(id)
                                if (x != null && y != null) {
                                    v?.x = if (dp == true) Util.toPX(it, x).toFloat() else x.toFloat()
                                    v?.y = if (dp == true) Util.toPX(it, y).toFloat() else y.toFloat()
                                }
                                if (top == true) {
                                    v?.bringToFront()
                                }
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                val v = o.root.findViewReimplemented<View>(id)
                                if (x != null && y != null) {
                                    v?.x = if (dp == true) Util.toPX(o.context, x).toFloat() else x.toFloat()
                                    v?.y = if (dp == true) Util.toPX(o.context, y).toFloat() else y.toFloat()
                                }
                                if (top == true) {
                                    v?.bringToFront()
                                }
                            }
                        }
                    }
                    return true
                }
                "setWidth" -> {
                    setDimension(m, activities, overlays, app)
                    return true
                }
                "setHeight" -> {
                    setDimension(m, activities, overlays, app)
                    return true
                }
                "getDimensions" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    val v = it.findViewReimplemented<View>(id)
                                    if (v != null) {
                                        Util.sendMessage(out, ConnectionHandler.gson.toJson(arrayOf(v.width, v.height)))
                                    } else {
                                        Util.sendMessage(out, ConnectionHandler.gson.toJson(arrayOf(0, 0)))
                                    }
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    val v = o.root.findViewReimplemented<View>(id)
                                    if (v != null) {
                                        Util.sendMessage(out, ConnectionHandler.gson.toJson(arrayOf(v.width, v.height)))
                                    } else {
                                        Util.sendMessage(out, ConnectionHandler.gson.toJson(arrayOf(0, 0)))
                                    }
                                }
                            }
                        }
                    }
                    return true
                }
                "setText" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val text = m.params?.get("text")?.asString
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    val tv = it.findViewReimplemented<TextView>(id)
                                    tv?.text = text
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<TextView>(id)?.text = text
                                }
                            }
                        }
                    }
                    return true
                }
                "setStyledRows" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val rows = m.params?.get("rows")?.asJsonArray
                    val a = activities[aid]
                    if (rows != null && a != null) {
                        val styledRows = HashMap<Int, SpannableStringBuilder>()
                        for (row in rows) {
                            if (!row.isJsonObject) continue
                            val itemRow = row.asJsonObject
                            val id = itemRow.get("id")?.takeUnless { it.isJsonNull }?.asInt ?: continue
                            val runs = itemRow.get("runs")?.asJsonArray ?: continue
                            val text = SpannableStringBuilder()
                            for (run in runs) {
                                if (!run.isJsonObject) continue
                                val item = run.asJsonObject
                                val value = item.get("text")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                                val start = text.length
                                text.append(value)
                                val end = text.length
                                if (end == start) continue
                                item.get("foreground")?.takeUnless { it.isJsonNull }?.asInt?.let {
                                    text.setSpan(ForegroundColorSpan(it), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                                item.get("background")?.takeUnless { it.isJsonNull }?.asInt?.let {
                                    text.setSpan(BackgroundColorSpan(it), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                                val bold = item.get("bold")?.asBoolean == true
                                val italic = item.get("italic")?.asBoolean == true
                                if (bold || italic) {
                                    val style = if (bold && italic) Typeface.BOLD_ITALIC
                                                else if (bold) Typeface.BOLD else Typeface.ITALIC
                                    text.setSpan(StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                                if (item.get("underline")?.asBoolean == true)
                                    text.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                if (item.get("strikethrough")?.asBoolean == true)
                                    text.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            }
                            styledRows[id] = text
                        }
                        V0Shared.runOnUIThreadActivityStarted(a) { activity ->
                            for ((id, text) in styledRows) {
                                val textView = activity.findViewReimplemented<TextView>(id) ?: continue
                                textView.typeface = Typeface.MONOSPACE
                                textView.layoutDirection = View.LAYOUT_DIRECTION_LTR
                                textView.textDirection = View.TEXT_DIRECTION_LTR
                                textView.text = text
                            }
                        }
                    }
                    return true
                }
                "setSyntaxColors" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val spans = m.params?.get("spans")?.asJsonArray
                    val activity = activities[aid]
                    if (id != null && spans != null && activity != null) {
                        V0Shared.runOnUIThreadActivityStarted(activity) { root ->
                            val editable = root.findViewReimplemented<EditText>(id)?.text
                                as? Spannable ?: return@runOnUIThreadActivityStarted
                            editable.getSpans(0, editable.length, SyntaxColorSpan::class.java)
                                .forEach(editable::removeSpan)
                            for (entry in spans) {
                                if (!entry.isJsonObject) continue
                                val item = entry.asJsonObject
                                val start = item.get("start")?.asInt ?: continue
                                val end = item.get("end")?.asInt ?: continue
                                val color = item.get("color")?.asInt ?: continue
                                if (start < 0 || end <= start || end > editable.length) continue
                                editable.setSpan(SyntaxColorSpan(color), start, end,
                                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            }
                        }
                    }
                    return true
                }
                "setGravity" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val horizontal = m.params?.get("horizontal")?.asInt
                        val vertical = m.params?.get("vertical")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && horizontal != null && vertical != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    val tv = it.findViewReimplemented<TextView>(id)
                                    var grav = when (horizontal) {
                                        0 -> Gravity.START
                                        2 -> Gravity.END
                                        else -> Gravity.CENTER_HORIZONTAL
                                    }
                                    grav = grav or when (vertical) {
                                        0 -> Gravity.TOP
                                        2 -> Gravity.BOTTOM
                                        else -> Gravity.CENTER_VERTICAL
                                    }
                                    tv?.gravity = grav
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    val tv = o.root.findViewReimplemented<TextView>(id)
                                    var grav = when (horizontal) {
                                        0 -> Gravity.START
                                        2 -> Gravity.END
                                        else -> Gravity.CENTER_HORIZONTAL
                                    }
                                    grav = grav or when (vertical) {
                                        0 -> Gravity.TOP
                                        2 -> Gravity.BOTTOM
                                        else -> Gravity.CENTER_VERTICAL
                                    }
                                    tv?.gravity = grav
                                }
                            }
                        }
                    }
                    return true
                }
                "setBackgroundColor" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val color = m.params?.get("color")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && color != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    it.findViewReimplemented<View>(id)?.backgroundTintList = ColorStateList.valueOf(color)
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<View>(id)?.backgroundTintList = ColorStateList.valueOf(color)
                                }
                            }
                        }
                    }
                    return true
                }
                "setViewStyle" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val style = m.params?.get("style")?.asJsonObject
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (id != null && style != null) {
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) { activity ->
                                activity.findViewReimplemented<View>(id)?.let {
                                    ViewStyle.apply(it, style, activity.resources.displayMetrics.density)
                                }
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                o.root.findViewReimplemented<View>(id)?.let {
                                    ViewStyle.apply(it, style, o.root.resources.displayMetrics.density)
                                }
                            }
                        }
                    }
                    return true
                }
                "animateView" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val options = m.params?.get("options")?.asJsonObject
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (id != null && options != null) {
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) { activity ->
                                activity.findViewReimplemented<View>(id)?.let {
                                    ViewAnimation.start(it, aid!!, id, options,
                                        activity.resources.displayMetrics.density)
                                }
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                o.root.findViewReimplemented<View>(id)?.let {
                                    ViewAnimation.start(it, aid!!, id, options,
                                        o.root.resources.displayMetrics.density)
                                }
                            }
                        }
                    }
                    return true
                }
                "setTextColor" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val color = m.params?.get("color")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && color != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    it.findViewReimplemented<TextView>(id)?.setTextColor(color)
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<TextView>(id)?.setTextColor(color)
                                }
                            }
                        }
                    }
                    return true
                }
                "setProgress" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val progress = m.params?.get("progress")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && progress != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    it.findViewReimplemented<ProgressBar>(id)?.progress = progress
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<ProgressBar>(id)?.progress = progress
                                }
                            }
                        }
                    }
                    return true
                }
                "setRefreshing" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val refresh = m.params?.get("refresh")?.asBoolean
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && refresh != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    it.findViewReimplemented<SwipeRefreshLayout>(id)?.isRefreshing = refresh
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<SwipeRefreshLayout>(id)?.isRefreshing = refresh
                                }
                            }
                        }
                    }
                    return true
                }
                "getText" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        var text: String? = null
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStartedBlocking(a) {
                                    text = it.findViewReimplemented<TextView>(id)?.text?.toString()
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    text = o.root.findViewReimplemented<TextView>(id)?.text?.toString()
                                }
                            }
                        }
                        Util.sendMessage(out, ConnectionHandler.gson.toJson(text ?: ""))
                    } else {
                        Util.sendMessage(out, ConnectionHandler.gson.toJson(""))
                    }
                    return true
                }
                "setChecked" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    it.findViewReimplemented<CompoundButton>(id)?.isChecked = m.params?.get("checked")?.asBoolean ?: false
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<CompoundButton>(id)?.isChecked = m.params?.get("checked")?.asBoolean ?: false
                                }
                            }
                        }
                    }
                    return true
                }
                "hideSoftInput" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (id != null) {
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                val v = it.findViewReimplemented<View>(id)
                                val im = it.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                if (v != null) im?.hideSoftInputFromWindow(v.windowToken, 0)
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                val v = o.root.findViewReimplemented<View>(id)
                                val im = App.APP?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                if (v != null) im?.hideSoftInputFromWindow(v.windowToken, 0)
                            }
                        }
                    }
                    return true
                }
                "requestFocus" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    val v = it.findViewReimplemented<View>(id)
                                    if (v != null) {
                                        v.requestFocus()
                                        if (m.params?.get("forcesoft")?.asBoolean == true) {
                                            val im = it.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                            im?.showSoftInput(v, 0)
                                        }
                                    }
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    val v = o.root.findViewReimplemented<View>(id)
                                    if (v != null) {
                                        v.requestFocus()
                                        if (m.params?.get("forcesoft")?.asBoolean == true) {
                                            val im = App.APP?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                            im?.showSoftInput(v, 0)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    return true
                }
                "setScrollPosition" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val x = m.params?.get("x")?.asInt
                        val y = m.params?.get("y")?.asInt
                        val soft = m.params?.get("soft")?.asBoolean
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && x != null && y != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    val v = it.findViewReimplemented<View>(id)
                                    if (v is NestedScrollView || v is HorizontalScrollView) {
                                        if (soft == true) {
                                            if (v is NestedScrollView) {
                                                v.smoothScrollTo(x, y)
                                            } else {
                                                if (v is HorizontalScrollView) {
                                                    v.smoothScrollTo(x, y)
                                                } else {
                                                    v.scrollTo(x, y)
                                                }
                                            }
                                        } else {
                                            v.scrollTo(x, y)
                                        }
                                    }
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    val v = o.root.findViewReimplemented<View>(id)
                                    if (v is NestedScrollView || v is HorizontalScrollView) {
                                        if (soft == true) {
                                            if (v is NestedScrollView) {
                                                v.smoothScrollTo(x, y)
                                            } else {
                                                if (v is HorizontalScrollView) {
                                                    v.smoothScrollTo(x, y)
                                                } else {
                                                    v.scrollTo(x, y)
                                                }
                                            }
                                        } else {
                                            v.scrollTo(x, y)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    return true
                }
                "getScrollPosition" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    val v = it.findViewReimplemented<View>(id)
                                    if (v is NestedScrollView || v is HorizontalScrollView) {
                                        Util.sendMessage(out, ConnectionHandler.gson.toJson(arrayOf(v.scrollX, v.scrollY)))
                                    } else {
                                        Util.sendMessage(out, ConnectionHandler.gson.toJson(arrayOf(0, 0)))
                                    }
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    val v = o.root.findViewReimplemented<View>(id)
                                    if (v is NestedScrollView || v is HorizontalScrollView) {
                                        Util.sendMessage(out, ConnectionHandler.gson.toJson(arrayOf(v.scrollX, v.scrollY)))
                                    } else {
                                        Util.sendMessage(out, ConnectionHandler.gson.toJson(arrayOf(0, 0)))
                                    }
                                }
                            }
                        }
                    }
                    return true
                }
                "setList" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val list = m.params?.get("list")?.asJsonArray
                        val options = LinkedList<String>()
                        if (list != null) {
                            for (a in list) {
                                if (! a.isJsonPrimitive || ! a.asJsonPrimitive.isString) {
                                    return true
                                } else {
                                    options.add(a.asString)
                                }
                            }
                        } else {
                            return true
                        }
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStartedBlocking(a) {
                                    val v = it.findViewReimplemented<View>(id)
                                    if (v is Spinner)
                                        v.adapter = ArrayAdapter(it, R.layout.spinner_text, options)
                                    if (v is TabLayout) {
                                        v.removeAllTabs()
                                        for (tab in options) {
                                            val t = v.newTab()
                                            t.text = tab
                                            v.addTab(t)
                                        }
                                    }
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    val v = o.root.findViewReimplemented<View>(id)
                                    if (v is Spinner)
                                        v.adapter = ArrayAdapter(app, R.layout.spinner_text, options)
                                    if (v is TabLayout) {
                                        v.removeAllTabs()
                                        for (tab in options) {
                                            val t = TabLayout.Tab()
                                            t.text = tab
                                            v.addTab(t)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    return true
                }
                "setRecyclerItems" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val items = m.params?.get("items")?.asJsonArray ?: return true
                    val images = m.params?.get("images")?.asJsonObject
                    val decoded = RecyclerListAdapter.fromJson(app, items, images)
                    val keepScroll = m.params?.get("keepScroll")?.asBoolean ?: false
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (id != null && a != null) {
                        V0Shared.runOnUIThreadActivityStarted(a) {
                            val v = it.findViewReimplemented<View>(id)
                            if (v is RecyclerView && v.adapter is RecyclerListAdapter) {
                                (v.adapter as RecyclerListAdapter).submitItems(decoded)
                                if (!keepScroll) v.scrollToPosition(0)
                            }
                        }
                    }
                    if (id != null && o != null) {
                        Util.runOnUIThreadBlocking {
                            val v = o.root.findViewReimplemented<View>(id)
                            if (v is RecyclerView && v.adapter is RecyclerListAdapter) {
                                (v.adapter as RecyclerListAdapter).submitItems(decoded)
                                if (!keepScroll) v.scrollToPosition(0)
                            }
                        }
                    }
                    return true
                }
                "setElectronBackgroundThrottling" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val enabled = m.params?.get("enabled")?.asBoolean
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (id != null && enabled != null) {
                        fun update(view: View?) {
                            if (view is WebView) {
                                ElectronBridge.setBackgroundThrottling(view, enabled)
                            }
                        }
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                update(it.findViewReimplemented<View>(id))
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                update(o.root.findViewReimplemented<View>(id))
                            }
                        }
                    }
                    return true
                }
                "clearWebViewCache" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val a = activities[aid]
                    val o = overlays[aid]
                    var cleared = false
                    if (id != null) {
                        fun clear(view: View?) {
                            if (view is WebView) {
                                view.clearCache(true)
                                cleared = true
                            }
                        }
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStartedBlocking(a) {
                                clear(it.findViewReimplemented<View>(id))
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                clear(o.root.findViewReimplemented<View>(id))
                            }
                        }
                    }
                    Util.sendMessage(out, ConnectionHandler.gson.toJson(cleared))
                    return true
                }
                "clearWebViewSiteData" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val url = m.params?.get("url")?.asString
                    val uri = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
                    val scheme = uri?.scheme?.lowercase(Locale.ROOT)
                    val validUrl = uri != null && scheme != null && scheme in setOf("http", "https") &&
                        !uri.host.isNullOrBlank() && uri.userInfo == null
                    val activity = activities[aid]
                    val overlay = overlays[aid]
                    var webViewExists = false
                    if (id != null) {
                        fun find(view: View?) {
                            if (view is WebView) webViewExists = true
                        }
                        if (activity != null) {
                            V0Shared.runOnUIThreadActivityStartedBlocking(activity) {
                                find(it.findViewReimplemented<View>(id))
                            }
                        }
                        if (overlay != null) {
                            Util.runOnUIThreadBlocking {
                                find(overlay.root.findViewReimplemented<View>(id))
                            }
                        }
                    }
                    if (!validUrl || !webViewExists ||
                        !WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
                        Util.sendMessage(out, ConnectionHandler.gson.toJson(false))
                        return true
                    }
                    try {
                        Util.runOnUIThreadBlocking {
                            WebStorageCompat.deleteBrowsingDataForSite(
                                WebStorage.getInstance(), url!!,
                                Executor { task -> Thread(task, "nexa-site-data-clear").start() },
                                Runnable {
                                    Util.sendMessage(out, ConnectionHandler.gson.toJson(true))
                                }
                            )
                        }
                    } catch (_: Exception) {
                        Util.sendMessage(out, ConnectionHandler.gson.toJson(false))
                    }
                    return true
                }
                "clearElectronStorage" -> {
                    val profileName = m.params?.get("profileName")?.asString
                    val canClear = profileName != null &&
                        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
                        WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)
                    val profile = if (canClear) {
                        ProfileStore.getInstance().getProfile(profileName!!)
                    } else null
                    if (profile == null) {
                        Util.sendMessage(out, ConnectionHandler.gson.toJson(false))
                        return true
                    }
                    try {
                        Util.runOnUIThreadBlocking {
                            WebStorageCompat.deleteBrowsingData(
                                profile.getWebStorage(),
                                Executor { task -> Thread(task, "nexa-storage-clear").start() },
                                Runnable {
                                    Util.sendMessage(out, ConnectionHandler.gson.toJson(true))
                                }
                            )
                        }
                    } catch (_: Exception) {
                        Util.sendMessage(out, ConnectionHandler.gson.toJson(false))
                    }
                    return true
                }
                "deleteElectronProfile" -> {
                    val profileName = m.params?.get("profileName")?.asString
                    var deleted = false
                    if (profileName != null && profileName.matches(
                            Regex("nexa_[a-f0-9]{32}_[a-f0-9]{16}")) &&
                        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                        try {
                            Util.runOnUIThreadBlocking {
                                deleted = ProfileStore.getInstance().deleteProfile(profileName)
                            }
                        } catch (_: Exception) {
                            deleted = false
                        }
                    }
                    Util.sendMessage(out, ConnectionHandler.gson.toJson(deleted))
                    return true
                }
                "setElectronWebRequestEnabled" -> {
                    val profileName = m.params?.get("profileName")?.asString
                    val enabled = m.params?.get("enabled")?.asBoolean
                    if (profileName != null && enabled != null && profileName.matches(
                            Regex("nexa_[a-f0-9]{32}(?:_[a-f0-9]{16})?"))) {
                        ElectronBridge.setWebRequestEnabled(profileName, enabled)
                    }
                    return true
                }
                "electronCookies" -> {
                    val profileName = m.params?.get("profileName")?.asString
                    val canUseProfiles = profileName != null &&
                        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
                    val profile = if (canUseProfiles) {
                        ProfileStore.getInstance().getProfile(profileName!!)
                    } else null
                    if (profile == null) {
                        Util.sendMessage(out, ConnectionHandler.gson.toJson(
                            mapOf("error" to "Android WebView profile is unavailable")))
                        return true
                    }
                    val cookies = profile.cookieManager
                    val action = m.params?.get("action")?.asString
                    val url = m.params?.get("url")?.asString
                    val uri = url?.let { Uri.parse(it) }
                    if (action !in setOf("get", "set", "remove") || url.isNullOrBlank() ||
                        uri == null || uri.host == null ||
                        uri.scheme !in setOf("http", "https") || uri.userInfo != null) {
                        Util.sendMessage(out, ConnectionHandler.gson.toJson(
                            mapOf("error" to "invalid Electron cookie operation")))
                        return true
                    }
                    when (action) {
                        "get" -> {
                            val wantedName = m.params?.get("name")?.asString
                            val result = (cookies.getCookie(url!!) ?: "")
                                .split(';')
                                .mapNotNull { part ->
                                    val split = part.indexOf('=')
                                    if (split <= 0) return@mapNotNull null
                                    val name = part.substring(0, split).trim()
                                    val value = part.substring(split + 1).trim()
                                    if (wantedName != null && wantedName != name) null
                                    else mapOf("name" to name, "value" to value)
                                }
                            Util.sendMessage(out, ConnectionHandler.gson.toJson(result))
                        }
                        "set" -> {
                            val details = m.params?.get("details")
                                ?.takeIf { it.isJsonObject }?.asJsonObject
                            val name = details?.get("name")?.takeIf { it.isJsonPrimitive }
                                ?.asString
                            val value = details?.get("value")?.takeIf { it.isJsonPrimitive }
                                ?.asString
                            if (name.isNullOrEmpty() || value == null ||
                                name.any { it <= ' ' || it == ';' || it == '=' || it == ',' } ||
                                value.any { it < ' ' || it == '\u007f' || it == ';' }) {
                                Util.sendMessage(out, ConnectionHandler.gson.toJson(
                                    mapOf("error" to "invalid Electron cookie name or value")))
                                return true
                            }
                            val cookie = StringBuilder("$name=$value")
                            val domain = details?.get("domain")?.takeIf { it.isJsonPrimitive }
                                ?.asString
                            if (!domain.isNullOrBlank()) {
                                if (!domain.matches(Regex("\\.?[A-Za-z0-9.-]+")) ||
                                    domain.contains("..")) {
                                    Util.sendMessage(out, ConnectionHandler.gson.toJson(
                                        mapOf("error" to "invalid Electron cookie domain")))
                                    return true
                                }
                                cookie.append("; Domain=").append(domain)
                            }
                            val path = details?.get("path")?.takeIf { it.isJsonPrimitive }
                                ?.asString
                            if (path != null) {
                                if (!path.startsWith("/") || path.contains(';') ||
                                    path.contains('\r') || path.contains('\n')) {
                                    Util.sendMessage(out, ConnectionHandler.gson.toJson(
                                        mapOf("error" to "invalid Electron cookie path")))
                                    return true
                                }
                                cookie.append("; Path=").append(path)
                            }
                            if (details?.get("secure")?.asBoolean == true) cookie.append("; Secure")
                            if (details?.get("httpOnly")?.asBoolean == true) cookie.append("; HttpOnly")
                            val expiration = details?.get("expirationDate")
                                ?.takeIf { it.isJsonPrimitive }?.asDouble
                            if (expiration != null) {
                                val maxAge = (expiration - System.currentTimeMillis() / 1000.0).toLong()
                                cookie.append("; Max-Age=").append(maxAge.coerceAtLeast(0))
                            }
                            when (details?.get("sameSite")?.takeIf { it.isJsonPrimitive }
                                ?.asString?.lowercase()) {
                                "strict" -> cookie.append("; SameSite=Strict")
                                "lax" -> cookie.append("; SameSite=Lax")
                                "no_restriction" -> cookie.append("; SameSite=None")
                            }
                            cookies.setCookie(url!!, cookie.toString()) { accepted ->
                                Util.sendMessage(out, ConnectionHandler.gson.toJson(accepted))
                            }
                        }
                        "remove" -> {
                            val name = m.params?.get("name")?.asString
                            if (name.isNullOrEmpty() || name.contains(';') || name.contains('=')) {
                                Util.sendMessage(out, ConnectionHandler.gson.toJson(
                                    mapOf("error" to "invalid Electron cookie name")))
                                return true
                            }
                            cookies.setCookie(url!!, "$name=; Max-Age=0; Path=/") { accepted ->
                                Util.sendMessage(out, ConnectionHandler.gson.toJson(accepted))
                            }
                        }
                    }
                    return true
                }
                "reloadWebView", "reloadWebViewIgnoringCache" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (id != null) {
                        fun reload(view: View?) {
                            if (view !is WebView) return
                            if (m.method == "reloadWebViewIgnoringCache") {
                                ElectronBridge.reloadIgnoringCache(view)
                            } else {
                                view.reload()
                            }
                        }
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                reload(it.findViewReimplemented<View>(id))
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                reload(o.root.findViewReimplemented<View>(id))
                            }
                        }
                    }
                    return true
                }
                "stopWebViewLoading" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val a = activities[aid]
                    val o = overlays[aid]
                    if (id != null) {
                        fun stop(view: View?) {
                            if (view is WebView) view.stopLoading()
                        }
                        if (a != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                stop(it.findViewReimplemented<View>(id))
                            }
                        }
                        if (o != null) {
                            Util.runOnUIThreadBlocking {
                                stop(o.root.findViewReimplemented<View>(id))
                            }
                        }
                    }
                    return true
                }
                "setVisibility" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val vis = m.params?.get("vis")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && vis != null && vis >= 0 && vis <= 2) {
                            fun setVisibility(view: View?) {
                                if (view == null) return
                                view.visibility = when (vis) {
                                    0 -> View.GONE
                                    1 -> View.INVISIBLE
                                    else -> View.VISIBLE
                                }
                                if (view is WebView) ElectronBridge.setVisible(view, vis == 2)
                            }
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    setVisibility(it.findViewReimplemented<View>(id))
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    setVisibility(o.root.findViewReimplemented<View>(id))
                                }
                            }
                        }
                    }
                    return true
                }
                "setClickable" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val clickable = m.params?.get("clickable")?.asBoolean
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && clickable != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    it.findViewReimplemented<View>(id)?.isClickable = clickable
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<View>(id)?.isClickable = clickable
                                }
                            }
                        }
                    }
                    return true
                }
                "setEnabled" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val enabled = m.params?.get("enabled")?.asBoolean
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && enabled != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    it.findViewReimplemented<View>(id)?.isEnabled = enabled
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<View>(id)?.isEnabled = enabled
                                }
                            }
                        }
                    }
                    return true
                }
                "selectTab" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val tab = m.params?.get("tab")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && tab != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) { it ->
                                    it.findViewReimplemented<TabLayout>(id)?.let { it.selectTab(it.getTabAt(tab)) }
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<TabLayout>(id)?.let { it.selectTab(it.getTabAt(tab)) }
                                }
                            }
                        }
                    }
                    return true
                }
                "selectItem" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val item = m.params?.get("item")?.asInt
                        val a = activities[aid]
                        val o = overlays[aid]
                        if (id != null && item != null) {
                            if (a != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) {
                                    it.findViewReimplemented<Spinner>(id)?.setSelection(item)
                                }
                            }
                            if (o != null) {
                                Util.runOnUIThreadBlocking {
                                    o.root.findViewReimplemented<Spinner>(id)?.setSelection(item)
                                }
                            }
                        }
                    }
                    return true
                }
                "allowJavascript" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        val allow = m.params?.get("allow")?.asBoolean
                        if (a != null && id != null && allow != null) {
                            if (allow == true) {
                                V0Shared.runOnUIThreadActivityStarted(a) { it ->
                                    //noinspection SetJavaScriptEnabled
                                    it.findViewReimplemented<WebView>(id)
                                        ?.let { it.settings.javaScriptEnabled = true }
                                }
                                Util.sendMessage(out, ConnectionHandler.gson.toJson(true))
                            } else {
                                V0Shared.runOnUIThreadActivityStarted(a) { it ->
                                    it.findViewReimplemented<WebView>(id)?.let { it.settings.javaScriptEnabled = false }
                                }
                                Util.sendMessage(out, ConnectionHandler.gson.toJson(false))
                            }
                        }
                    }
                    return true
                }
                "allowContentURI" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        val allow = m.params?.get("allow")?.asBoolean
                        if (a != null && id != null && allow != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) { it ->
                                it.findViewReimplemented<WebView>(id)?.let { it.settings.allowContentAccess = allow }
                            }
                        }
                    }
                    return true
                }
                "setDesktopMode" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val enabled = m.params?.get("enabled")?.asBoolean
                        val a = activities[aid]
                        if (a != null && id != null && enabled != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                it.findViewReimplemented<WebView>(id)?.let { webView ->
                                    val settings = webView.settings
                                    settings.useWideViewPort = enabled
                                    settings.loadWithOverviewMode = enabled
                                    if (enabled) {
                                        settings.userAgentString = desktopUserAgent(
                                            settings.userAgentString)
                                    }
                                }
                            }
                        }
                    }
                    return true
                }
                "setData" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val base64 = m.params?.get("base64")?.asBoolean
                        val a = activities[aid]
                        val doc = m.params?.get("doc")?.asString
                        val mime = m.params?.get("mime")?.asString ?: "text/html"
                        if (a != null && id != null && doc != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                if (base64 == true) {
                                    it.findViewReimplemented<WebView>(id)?.loadData(doc, mime, "base64")
                                } else {
                                    it.findViewReimplemented<WebView>(id)?.loadData(doc, mime, null)
                                }
                            }
                        }
                    }
                    return true
                }
                "loadURI" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        val uri = m.params?.get("uri")?.asString
                        if (a != null && id != null && uri != null) {
                            val headerObject = m.params?.get("headers")?.asJsonObject
                            val headers = linkedMapOf<String, String>()
                            if (headerObject != null) {
                                for ((name, value) in headerObject.entrySet()) {
                                    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) {
                                        return true
                                    }
                                    headers[name] = value.asString
                                }
                            }
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                val webView = it.findViewReimplemented<WebView>(id)
                                if (headers.isEmpty()) webView?.loadUrl(uri)
                                else webView?.loadUrl(uri, headers)
                            }
                        }
                    }
                    return true
                }
                "setWebViewUserAgent" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val userAgent = m.params?.get("userAgent")?.asString
                    val activity = activities[aid]
                    if (activity != null && id != null && userAgent != null) {
                        V0Shared.runOnUIThreadActivityStarted(activity) {
                            it.findViewReimplemented<WebView>(id)?.settings?.userAgentString = userAgent
                        }
                    }
                    return true
                }
                "allowNavigation" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        if (m.params != null) {
                            val aid = m.params?.get("aid")?.asInt
                            val id = m.params?.get("id")?.asInt
                            val a = activities[aid]
                            val allow = m.params?.get("allow")?.asBoolean
                            if (a != null && id != null && allow != null) {
                                V0Shared.runOnUIThreadActivityStarted(a) { it ->
                                    it.findViewReimplemented<WebView>(id)?.let { (it.webViewClient as GUIWebViewClient).allowNavigation = allow }
                                }
                            }
                        }
                    }
                    return true
                }
                "goBack" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        if (a != null && id != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                it.findViewReimplemented<WebView>(id)?.goBack()
                            }
                        }
                    }
                    return true
                }
                "goForward" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        if (a != null && id != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                it.findViewReimplemented<WebView>(id)?.goForward()
                            }
                        }
                    }
                    return true
                }
                "goBackOrForward" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val steps = m.params?.get("steps")?.asInt
                    val activity = activities[aid]
                    if (activity != null && id != null && steps != null) {
                        V0Shared.runOnUIThreadActivityStarted(activity) {
                            it.findViewReimplemented<WebView>(id)?.goBackOrForward(steps)
                        }
                    }
                    return true
                }
                "clearHistory" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val activity = activities[aid]
                    if (activity != null && id != null) {
                        V0Shared.runOnUIThreadActivityStarted(activity) {
                            it.findViewReimplemented<WebView>(id)?.clearHistory()
                        }
                    }
                    return true
                }
                "webviewBridgeReply" -> {
                    val aid = m.params?.get("aid")?.asInt
                    val id = m.params?.get("id")?.asInt
                    val message = m.params?.get("message")?.asString
                    val activity = activities[aid]
                    if (activity != null && id != null && message != null) {
                        V0Shared.runOnUIThreadActivityStarted(activity) {
                            it.findViewReimplemented<WebView>(id)?.let { webView ->
                                ElectronBridge.reply(webView, message)
                            }
                        }
                    }
                    return true
                }
                "evaluateJS" -> {
                    if (m.params != null) {
                        val aid = m.params?.get("aid")?.asInt
                        val id = m.params?.get("id")?.asInt
                        val a = activities[aid]
                        val code = m.params?.get("code")?.asString
                        if (a != null && id != null && code != null) {
                            V0Shared.runOnUIThreadActivityStarted(a) {
                                val w = it.findViewReimplemented<WebView>(id)
                                if (w != null && w.settings.javaScriptEnabled)
                                    w.evaluateJavascript(code, null)
                            }
                        }
                    }
                    return true
                }
            }
            return false
        }

        private fun setDimension(m: ConnectionHandler.Message, activities: MutableMap<Int, DataClasses.ActivityState>, overlays: MutableMap<Int, DataClasses.Overlay>, app: Context) {
            val aid = m.params?.get("aid")?.asInt
            val a = activities[aid]
            val id = m.params?.get("id")?.asInt
            val width = m.params?.get("width")
            val height = m.params?.get("height")
            val px = m.params?.get("px")?.asBoolean
            val o = overlays[aid]
            val el: JsonElement? = width ?: height
            fun set(pa: ViewGroup.LayoutParams, p: JsonPrimitive) {
                if (p.isString) {
                    if (p.asString == "MATCH_PARENT") {
                        if (width != null) {
                            pa.width = ViewGroup.LayoutParams.MATCH_PARENT
                        } else {
                            pa.height = ViewGroup.LayoutParams.MATCH_PARENT
                        }
                    }
                    if (p.asString == "WRAP_CONTENT") {
                        if (width != null) {
                            pa.width = ViewGroup.LayoutParams.WRAP_CONTENT
                        } else {
                            pa.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                    }
                }
                if (p.isNumber) {
                    if (width != null) {
                        pa.width = if (px == true) p.asInt else Util.toPX(app, p.asInt)
                    } else {
                        pa.height = if (px == true) p.asInt else Util.toPX(app, p.asInt)
                    }
                }
            }
            if (id != null && el?.isJsonPrimitive == true) {
                val p = el.asJsonPrimitive
                if (a != null) {
                    V0Shared.runOnUIThreadActivityStarted(a) {
                        val v = it.findViewReimplemented<View>(id)
                        val pa = v?.layoutParams
                        if (pa != null) {
                            set(pa, p)
                            v.layoutParams = pa
                        }
                    }
                }
                if (o != null) {
                    Util.runOnUIThreadBlocking {
                        val v = o.root.findViewReimplemented<View>(id)
                        val pa = v?.layoutParams
                        if (pa != null) {
                            set(pa, p)
                            v.layoutParams = pa
                        }
                        v?.layoutParams = pa
                    }
                }
            }
        }
    }
}
