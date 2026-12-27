package me.iacn.biliroaming.hook

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.SpannableStringBuilder
import android.text.style.ClickableSpan
import android.view.View
import android.widget.FrameLayout
import android.widget.PopupWindow
import android.widget.TextView
import me.iacn.biliroaming.BiliBiliPackage.Companion.instance
import me.iacn.biliroaming.utils.*
import org.json.JSONObject

class CopyHook(classLoader: ClassLoader) : BaseHook(classLoader) {
    companion object {
        private val DYNAMIC_COPYABLE_IDS = arrayOf(
            "dy_card_text",
            "dy_opus_paragraph_desc",
            "dy_opus_paragraph_title",
            "dy_opus_copy_right_id",
            "dy_opus_paragraph_text",
        )
    }

    private val enhanceLongClickCopy = sPrefs.getBoolean("comment_copy_enhance", false)

    override fun startHook() {
        if (!sPrefs.getBoolean("comment_copy", false)) return
        instance.descCopyView().zip(instance.descCopy()).forEach { p ->
            val clazz = p.first ?: return@forEach
            val method = p.second ?: return@forEach
            clazz.replaceMethod(
                method,
                View::class.java,
                ClickableSpan::class.java
            ) { param ->
                if (!enhanceLongClickCopy) return@replaceMethod Unit

                param.thisObject.getFirstFieldByExactTypeOrNull<SpannableStringBuilder>()?.let {
                    val view = param.args[0] as View
                    showCopyDialog(view.context, it, param)
                } ?: (param.args[0] as? TextView)?.let { tv ->
                    showCopyDialog(tv.context, tv.text, param)
                }
            }
        }

        instance.dynamicDescHolderListeners().forEach { c ->
            c?.replaceMethod("onLongClick", View::class.java) { param ->
                if (!enhanceLongClickCopy)
                    return@replaceMethod true
                val itemView = param.args[0] as? View
                DYNAMIC_COPYABLE_IDS.asSequence().firstNotNullOfOrNull { n ->
                    getId(n).takeIf { it != 0 }?.let { itemView?.findViewById<TextView>(it) }
                }?.let { v ->
                    (if (instance.ellipsizingTextViewClass?.isInstance(v) == true) {
                        v.getFirstFieldByExactTypeOrNull()
                    } else v.text)?.also { text ->
                        showCopyDialog(v.context, text, param)
                    }
                } ?: Log.toast("找不到动态内容", true)
                true
            }
        }

        val commentCopyHook = fun(param: MethodHookParam, idName: String): Any? {
            if (!enhanceLongClickCopy) return true
            if (param.args[0] is FrameLayout) return param.invokeOriginalMethod()
            (param.args[0] as? View)?.findViewById<View>(getId(idName))?.let {
                if (instance.commentSpanTextViewClass?.isInstance(it) == true ||
                    instance.commentSpanEllipsisTextViewClass?.isInstance(it) == true
                ) it else null
            }?.let { view ->
                view.getFirstFieldByExactTypeOrNull<CharSequence>()?.also { text ->
                    showCopyDialog(view.context, text, param)
                }
            } ?: Log.toast("找不到评论内容", true)
            return true
        }
        instance.commentCopyClass?.replaceMethod("onLongClick", View::class.java) {
            commentCopyHook(it, "message")
        }
        instance.commentCopyNewClass?.replaceMethod("onLongClick", View::class.java) {
            commentCopyHook(it, "comment_message")
        }

        instance.descLongPressCopyClass?.let { c ->
            instance.descLongPressCopy()?.let { m ->
                val viewIndex = instance.descLongPressViewIndex()
                c.hookAfterAllMethods(m) { param ->
                    if (!enhanceLongClickCopy) return@hookAfterAllMethods
                    val tv = param.args.getOrNull(viewIndex) as? TextView ?: return@hookAfterAllMethods
                    tv.setOnLongClickListener { v ->
                        val text = tv.text
                        if (text.isNullOrEmpty()) return@setOnLongClickListener true
                        showCopyDialog(v.context, text) {
                            runCatching {
                                val cm = v.context.getSystemService(
                                    Context.CLIPBOARD_SERVICE
                                ) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("text", text))
                            }
                        }
                        true
                    }
                }
            }
        }

        instance.commentKntrDispatchClass?.let { c ->
            instance.commentKntrDispatch()?.let { m ->
                c.hookBeforeAllMethods(m) { param ->
                    // kntr 评论 PageStore 动作分发：参数为 ShowMoreMenu(overlay: MoreMenuOverlay)
                    // 长按进入时 overlay.fromLongPress=true，正文在 overlay.rawText
                    val action = param.args.getOrNull(0) ?: return@hookBeforeAllMethods
                    if (!enhanceLongClickCopy) return@hookBeforeAllMethods
                    val overlay = action.javaClass.declaredFields.firstOrNull {
                        !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                                it.type.declaredMethods.any { mm -> mm.name == "toString" && mm.parameterCount == 0 }
                    } ?.apply { isAccessible = true }?.get(action) ?: return@hookBeforeAllMethods
                    // MoreMenuOverlay.toString() 含 fromLongPress / rawText 语义标签，字符串形式不受混淆影响
                    val textStr = overlay.toString()
                    if (!textStr.startsWith("MoreMenuOverlay(")) return@hookBeforeAllMethods
                    if (!textStr.contains(", fromLongPress=true")) return@hookBeforeAllMethods
                    val rawText = parseRawText(textStr) ?: return@hookBeforeAllMethods
                    val activity = findResumeActivity() ?: return@hookBeforeAllMethods
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        runCatching {
                            showCopyDialog(activity, rawText) {
                                runCatching {
                                    val cm = activity.getSystemService(
                                        Context.CLIPBOARD_SERVICE
                                    ) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("text", rawText))
                                }
                            }
                        }
                    }
                    param.result = null
                }
            }
        }

        instance.comment3CopyClass?.let { c ->
            instance.comment3Copy()?.let { m ->
                instance.comment3ViewIndex().let { i ->
                    c.replaceAllMethods(m) { param ->
                        if (!enhanceLongClickCopy) return@replaceAllMethods true
                        val view = param.args[i] as View
                        view.getFirstFieldByExactTypeOrNull<CharSequence>()?.also { text ->
                            showCopyDialog(view.context, text, param)
                        }
                        return@replaceAllMethods true
                    }
                }
            }
        }

        if (!enhanceLongClickCopy) return
        val onClickName = instance.onOperateClick() ?: return
        val contentStringName = instance.getContentString() ?: return
        val hostClassName = instance.operateClickHostClass() ?: return
        val hostClass = hostClassName.from(mClassLoader) ?: return
        val hookMethod = hostClass.declaredMethods.find { it.name == onClickName } ?: return

        fun parseContentText(json: String): String? = runCatchingOrNull { json.toJSONObject() }?.run {
            optString("content").ifEmpty {
                buildString {
                    appendLine(optString("title").trim())
                    appendLine(optString("text").trim())
                    optJSONArray("modules")?.run {
                        asSequence<JSONObject>().map {
                            it.optString("title") + "：" + it.optString("detail")
                        }.joinToString("\n").run { append(this) }
                    }
                }.run { removeSuffix("\n") }
            }.ifEmpty { null }
        }

        hookMethod.hookBeforeMethod { param ->
            // Repost guard: last arg == first arg
            if (param.args.size >= 2 && param.args.last() != param.args.first()) return@hookBeforeMethod

            val hostClass = param.thisObject.javaClass

            // Activity: try this first, then search for captured field
            val activity = (param.thisObject as? Activity)
                ?: hostClass.declaredFields.find {
                    Activity::class.java.isAssignableFrom(it.type)
                }?.apply { isAccessible = true }?.get(param.thisObject) as? Activity
                ?: return@hookBeforeMethod

            // Typed message: try args[1] first, then search for field with getContentString
            val typedMsg = param.args.getOrNull(1)
                ?: hostClass.declaredFields.find {
                    runCatching { it.type.getMethod(contentStringName) }.isSuccess
                }?.apply { isAccessible = true }?.get(param.thisObject)
                ?: return@hookBeforeMethod

            val json = typedMsg.callMethodOrNullAs<String>(contentStringName) ?: return@hookBeforeMethod
            val text = parseContentText(json) ?: return@hookBeforeMethod
            showCopyDialog(activity, text, param)

            // Dismiss popup: try args[6] first, then search for PopupWindow field
            (param.args.getOrNull(6)
                ?: hostClass.declaredFields.find {
                    PopupWindow::class.java.isAssignableFrom(it.type)
                }?.apply { isAccessible = true }?.get(param.thisObject))
                ?.callMethodOrNull("dismiss")

            param.result = null
        }
    }

    private fun findResumeActivity(): Activity? {
        return runCatching {
            val at = "android.app.ActivityThread".findClassOrNull(null)
                ?.callStaticMethod("currentActivityThread") ?: return@runCatching null
            val activities = at.getObjectFieldAs<Map<*, *>>("mActivities")
            for ((_, record) in activities) {
                val activity = record?.getObjectFieldAs<Activity>("activity")
                if (activity != null && !activity.isFinishing && !activity.isDestroyed) return@runCatching activity
            }
            null
        }.getOrNull()
    }

    private fun parseRawText(overlayStr: String): String? {
        val key = ", rawText="
        val start = overlayStr.indexOf(key)
        if (start < 0) return null
        val textStart = start + key.length
        val end = overlayStr.indexOf(", isTopComment=", textStart)
        if (end < 0) return null
        return overlayStr.substring(textStart, end).takeIf { it.isNotEmpty() }
    }

    private fun extractCommentText(item: Any?): String? {
        if (item == null) return null
        return runCatching {
            val method = item.javaClass.declaredMethods.firstOrNull { m ->
                if (m.parameterCount != 0 || m.isSynthetic) return@firstOrNull false
                val rt = m.returnType
                if (!rt.name.startsWith("com.bilibili.app.comment3.data.model")) return@firstOrNull false
                val fields = rt.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
                fields.count { it.type == String::class.java } == 1 &&
                        fields.any { List::class.java.isAssignableFrom(it.type) }
            } ?: return@runCatching null
            method.isAccessible = true
            val content = method.invoke(item) ?: return@runCatching null
            val field = content.javaClass.declaredFields.firstOrNull {
                it.type == String::class.java && !java.lang.reflect.Modifier.isStatic(it.modifiers)
            } ?: return@runCatching null
            field.isAccessible = true
            field.get(content) as? String
        }.getOrNull()
    }

    private fun showCopyDialog(context: Context, text: CharSequence, param: MethodHookParam) {
        showCopyDialog(context, text) { param.invokeOriginalMethod() }
    }

    private fun showCopyDialog(context: Context, text: CharSequence, onCopyAll: () -> Unit) {
        val appDialogTheme = getResId("AppTheme.Dialog.Alert", "style")
        AlertDialog.Builder(context, appDialogTheme).run {
            setTitle("自由复制内容")
            setMessage(text)
            setPositiveButton("分享") { _, _ ->
                context.startActivity(
                    Intent.createChooser(
                        Intent().apply {
                            action = Intent.ACTION_SEND
                            putExtra(Intent.EXTRA_TEXT, text)
                            type = "text/plain"
                        }, "分享评论内容"
                    )
                )
            }
            setNeutralButton("复制全部") { _, _ ->
                onCopyAll()
            }
            setNegativeButton(android.R.string.cancel, null)
            show()
        }.apply {
            findViewById<TextView>(android.R.id.message).setTextIsSelectable(true)
        }
    }
}
