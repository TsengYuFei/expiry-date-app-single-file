package tw.expirybook

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.text.*
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.ItemDecoration
import androidx.recyclerview.widget.RecyclerView.LayoutParams
import androidx.recyclerview.widget.RecyclerView.NO_POSITION
import androidx.recyclerview.widget.RecyclerView.State
import androidx.recyclerview.widget.RecyclerView.ViewHolder
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var root: LinearLayout
    private var filter=Filter()
    private var page="home"
    private var opened=0L
    private var captureDraft: (() -> Bundle)?=null
    private var feedback: Toast?=null
    private val green=AtelierPalette.sage
    private val ink=AtelierPalette.ink
    private val muted=AtelierPalette.muted
    private val paper=AtelierPalette.paper
    private val surface=AtelierPalette.surface
    private val border=AtelierPalette.line
    private val rust=AtelierPalette.rose
    private var tagDraft: LongArray?=null
    private var tagOrder: TagOrderView?=null
    private var tagSavedIds=emptyList<Long>()
    private lateinit var pageScroll: ScrollView
    private lateinit var headerBar: LinearLayout
    private val colors=TagStyles.colors
    private val icons=TagStyles.icons
    private val handler=Handler(Looper.getMainLooper())
    private var shownDate=Rules.today()
    private val dateRefresh=object: Runnable { override fun run() { if(page=="home" && shownDate!=Rules.today()) { shownDate=Rules.today(); home() }; handler.postDelayed(this,60000) } }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state); store=Store(this)
        if(state!=null) {
            val tags=state.getLongArray("filterTags")?.toSet()
                ?: setOfNotNull(state.getLong("tag",-1).takeIf { it>=0 })
            filter=Filter(state.getString("query", ""),tags,state.getInt("status"),state.getString("from"),state.getString("to"))
        }
        if(Build.VERSION.SDK_INT>=33) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { navigateBack() }
        tagDraft=state?.getLongArray("tagDraft")
        home()
        if(state==null) openIntent(intent) else {
            val id=state.getLong("opened",0)
            when(state.getString("page")) {
                "detail" -> detail(id)
                "edit" -> edit(store.items().find { it.id==id },state.getBundle("draft"))
                "settings" -> settingsMenu()
                "notifications" -> notifications(state.getBundle("draft"))
                "tags" -> tagsPage()
                "tagEdit" -> tagEditor(store.tags().find { it.id==id },state.getBundle("draft"))
                "date" -> dateFilter()
            }
        }
    }
    override fun onResume() { super.onResume(); Reminders.refresh(this); handler.postDelayed(dateRefresh,60000) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(dateRefresh) }
    override fun onDestroy() { store.close(); super.onDestroy() }
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        if(page=="tags") tagDraft=tagOrder?.orderedIds?.toLongArray()
        out.putLongArray("tagDraft",tagDraft)
        out.putString("query",filter.query)
        out.putLongArray("filterTags",filter.tags.toLongArray())
        out.putInt("status",filter.status)
        out.putString("from",filter.from)
        out.putString("to",filter.to)
        out.putString("page",page)
        out.putLong("opened",opened)
        out.putBundle("draft",captureDraft?.invoke())
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); openIntent(intent) }
    private fun openIntent(intent: Intent) { val id=intent.getLongExtra("item",0); if(id!=0L && store.items().any { it.id==id }) detail(id) }
    // API 33+ uses the native OnBackInvokedDispatcher registered above; this handles API 24–32.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Deprecated("Platform back compatibility") override fun onBackPressed() { navigateBack() }
    private fun navigateBack() {
        when(page) { "home" -> finish(); "edit" -> confirm("放棄尚未儲存的修改？") { if(opened==0L) home() else detail(opened) }; "tags" -> leaveTags(); "notifications" -> settingsMenu(); "tagEdit" -> confirm("放棄尚未儲存的修改？") { tagsPage() }; else -> home() }
    }
    private fun dp(n: Int)=(n*resources.displayMetrics.density).toInt()
    private fun text(value: String,size: Float=16f,bold: Boolean=false)=TextView(this).apply { text=value; textSize=size; setTextColor(ink); typeface=Typeface.create(if(bold) "sans-serif-medium" else "sans-serif",Typeface.NORMAL); setPadding(0,dp(5),0,dp(5)); includeFontPadding=false }
    private fun shape(color: Int,radius: Int=10,stroke: Int?=null)=GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat(); if(stroke!=null) setStroke(dp(1),stroke) }
    private fun wash(color: Int,amount: Float=.2f)=AtelierPalette.tint(color,amount)
    private fun pigment(color: Int)=AtelierPalette.pigment(color)
    private fun onColor(color: Int)=if(TagStyles.lightText(color)) Color.WHITE else ink
    private fun panel(fill: Int=paper,edge: Int?=null)=GreenPanelDrawable(resources.displayMetrics.density,fill,edge)
    private fun rule(body: LinearLayout) { body.addView(View(this).apply { background=GreenPanelDrawable(resources.displayMetrics.density,Color.TRANSPARENT,divider=true); importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },LinearLayout.LayoutParams(-1,dp(12))) }
    private fun glyph(name: String,color: Int=ink,size: Int=22)=LineIcon(name,color,dp(size))
    private fun iconButton(icon: String,label: String,color: Int=ink,action: ()->Unit)=ImageButton(this).apply {
        setImageDrawable(glyph(icon,color)); contentDescription=label; tooltipTextCompat(label)
        background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x188FA394),shape(Color.TRANSPARENT,24),null)
        setPadding(dp(12),dp(12),dp(12),dp(12)); minimumWidth=dp(48); minimumHeight=dp(48)
        layoutParams=LinearLayout.LayoutParams(dp(48),dp(48)); setOnClickListener { action() }
    }
    private fun View.tooltipTextCompat(label: String) { if(Build.VERSION.SDK_INT>=26) tooltipText=label }
    private fun spacer(body: LinearLayout,height: Int=16) { body.addView(View(this),LinearLayout.LayoutParams(1,dp(height))) }
    private fun section(body: LinearLayout,label: String) { spacer(body,12); body.addView(text(label,12f,true).apply { setTextColor(muted); setCompoundDrawablesRelativeWithIntrinsicBounds(glyph(when { label.contains("時間")->"clock"; (label.contains("日期") || label=="有效期限")->"calendar"; label=="物品名稱"->"日用品"; label=="分類"->"標籤"; label=="備註"->"edit"; else->"bell" },green,14),null,null,null); compoundDrawablePadding=dp(6) }); spacer(body,6) }
    private fun button(value: String,action: ()->Unit)=Button(this).apply {
        text=value; contentDescription=value; isAllCaps=false; textSize=14f; typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        val primary=value in listOf("新增","儲存","套用","儲存排序","選擇")
        setTextColor(if(primary) Color.WHITE else if(value=="刪除") rust else ink)
        background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x188FA394),shape(if(primary) green else paper,8,if(primary) null else border),null)
        elevation=0f; stateListAnimator=null; minHeight=dp(48); minimumHeight=dp(48); minWidth=dp(72); setPadding(dp(18),dp(9),dp(18),dp(9))
        layoutParams=LinearLayout.LayoutParams(-2,-2).apply { topMargin=dp(5); bottomMargin=dp(5) }; setOnClickListener { action() }
    }
    private fun pinAction(label: String,leading: View?=null,action: ()->Unit) {
        val footer=row().apply { setPadding(0,dp(8),0,dp(4)); setBackgroundColor(surface) }
        if(leading!=null) footer.addView(leading)
        footer.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        footer.addView(button(label,action),LinearLayout.LayoutParams(dp(132),dp(48))); root.addView(footer)
    }
    private fun column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun row()=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
    private fun field(label: String,initial: String="",multi: Boolean=false)=EditText(this).apply {
        hint=label; contentDescription=label; setText(initial); textSize=if(label=="物品名稱" || label=="標籤名稱") 26f else 16f
        setTextColor(ink); setHintTextColor(muted); setSingleLine(!multi)
        inputType=if(multi) android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE else android.text.InputType.TYPE_CLASS_TEXT
        if(multi) minLines=2
        background=shape(paper,14,border)
        setPadding(dp(12),dp(12),dp(12),dp(12)); minHeight=dp(54)
        layoutParams=LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(6); bottomMargin=dp(12) }
    }
    private fun styleSwitch(view: Switch) { view.setTextColor(ink); view.textSize=16f; view.background=shape(surface,14); view.setPadding(dp(4),dp(8),dp(4),dp(8)); view.minHeight=dp(52); view.layoutParams=LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4); bottomMargin=dp(4) } }
    private fun menuRow(icon: String,label: String,action: ()->Unit): LinearLayout = row().apply {
        setPadding(0,dp(14),0,dp(14)); minimumHeight=dp(70)
        addView(ImageView(this@MainActivity).apply { setImageDrawable(glyph(icon,ink,21)); background=shape(surface,24); setPadding(dp(12),dp(12),dp(12),dp(12)) },LinearLayout.LayoutParams(dp(46),dp(46)))
        addView(text(label,16f).apply { setPadding(dp(14),0,0,0) },LinearLayout.LayoutParams(0,-2,1f))
        addView(ImageView(this@MainActivity).apply { setImageDrawable(glyph("arrow",muted,16)) },LinearLayout.LayoutParams(dp(26),dp(26)))
        isClickable=true; contentDescription=label; setOnClickListener { action() }; layoutParams=LinearLayout.LayoutParams(-1,-2)
    }
    private fun offsetPicker(initial: Int,change: (Int)->Unit): LinearLayout {
        val area=column(); var selected=initial
        fun draw() {
            area.removeAllViews()
            Rules.offsets.indices.toList().chunked(4).forEach { group -> val r=row(); group.forEach { index ->
                val value=Rules.offsets[index]
                r.addView(button(Rules.offsetNames[index]) { selected=value; change(value); draw() }.apply {
                    background=shape(if(value==selected) AtelierPalette.mint else surface,24); setTextColor(if(value==selected) green else ink); textSize=12f; minWidth=0; minimumWidth=0; setPadding(dp(3),dp(8),dp(3),dp(8)); isSelected=value==selected; contentDescription="通知日期 ${Rules.offsetNames[index]}"
                },LinearLayout.LayoutParams(0,dp(48),1f).apply { setMargins(0,dp(4),dp(5),dp(4)) })
            }; if(group.size<4) r.addView(View(this),LinearLayout.LayoutParams(0,1,(4-group.size).toFloat())); area.addView(r) }
        }; draw(); return area
    }
    private fun enableTree(view: View,enabled: Boolean) { view.isEnabled=enabled; if(view is ViewGroup) for(index in 0 until view.childCount) enableTree(view.getChildAt(index),enabled) }
    private fun start(name: String,title: String,back: ()->Unit={home()}): LinearLayout {
        page=name; captureDraft=null; setContentView(R.layout.activity_main); root=findViewById(R.id.root)
        root.setBackgroundColor(surface)
        root.setOnApplyWindowInsetsListener { v,insets -> val s=insets.systemWindowInsetTop; v.setPadding(dp(16),dp(6)+s,dp(16),dp(6)+insets.systemWindowInsetBottom); insets }
        root.requestApplyInsets()
        headerBar=row(); if(name!="home") headerBar.addView(iconButton("back","返回",action=back))
        if(name=="home") headerBar.addView(ImageView(this).apply { setImageDrawable(glyph("leaf",green,26)); importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },LinearLayout.LayoutParams(dp(28),dp(38)).apply { rightMargin=dp(10) })
        headerBar.addView(text(title,if(name=="home") 20f else 21f,false).apply { letterSpacing=.01f },LinearLayout.LayoutParams(0,-2,1f)); root.addView(headerBar)
        val body=column().apply { setPadding(0,dp(10),0,dp(12)) }; pageScroll=ScrollView(this); pageScroll.isFillViewport=true; pageScroll.isVerticalScrollBarEnabled=false; pageScroll.addView(body); root.addView(pageScroll,LinearLayout.LayoutParams(-1,0,1f)); return body
    }
    private fun toast(s: String) { feedback?.cancel(); feedback=Toast.makeText(this,s,Toast.LENGTH_SHORT).also { it.show() } }
    private fun attempt(block: ()->Unit) { try { block() } catch(e: IllegalArgumentException) { toast(e.message ?: "資料有誤") } }
    private fun confirm(title: String,positive: String="確定",action: ()->Unit) { AlertDialog.Builder(this).setTitle(title).setNegativeButton("取消",null).setPositiveButton(positive) { _,_->action() }.show() }
    private fun saveAction(block: ()->Unit) { attempt { block(); Reminders.refresh(this) } }
    private fun tagText(tag: Tag)=tag.name
    private fun tagChip(tag: Tag,selected: Boolean=false,action: ()->Unit): Button = button(tag.name,action).apply {
        minHeight=dp(48); minimumHeight=dp(48); setPadding(dp(10),dp(7),dp(10),dp(7)); minWidth=0; minimumWidth=0
        textSize=12f; compoundDrawablePadding=dp(6)
        accessibilityDelegate=object: View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(host: View,info: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host,info); info.isCheckable=true; info.isChecked=host.isSelected } }
        showTagSelection(this,tag,selected)
    }
    private fun showTagSelection(chip: Button,tag: Tag,selected: Boolean) = with(chip) {
        val foreground=if(selected) Color.WHITE else ink
        setTextColor(foreground); isSelected=selected
        setCompoundDrawablesRelativeWithIntrinsicBounds(glyph(tag.icon,if(selected) Color.WHITE else tag.color,16),null,glyph(if(selected) "check" else "plus",foreground,15),null)
        background=shape(if(selected) green else paper,12,if(selected) green else border)
        contentDescription="標籤 ${tag.name} ${if(selected) "已選取" else "未選取"}"
    }
    private fun chips(tags: List<Tag>,makeChip: (Tag)->Button): LinearLayout {
        val wrap=column()
        for (group in tags.chunked(2)) {
            val tagRow=row()
            for (tag in group) {
                tagRow.addView(makeChip(tag),LinearLayout.LayoutParams(0,-2,1f).apply {
                    setMargins(0,dp(4),dp(6),dp(4))
                })
            }
            if (group.size==1) tagRow.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
            wrap.addView(tagRow)
        }
        return wrap
    }
    private fun home(revealTag: Long?=null) {
        start("home","有效期限簿")
        root.removeView(pageScroll)
        val content=column()
        val homeScroll=ScrollView(this).apply { isVerticalScrollBarEnabled=false; addView(content) }
        headerBar.addView(iconButton("settings","設定",green) { settingsMenu() })
        val inventory=store.items(); val today=Rules.today()
        val active=inventory.count { it.status==0 }; val attention=Rules.attentionCount(inventory,today)
        val amber=Color.rgb(133,69,8); val amberFill=Color.rgb(247,193,86); val expired=Color.rgb(151,38,48)
        val summary=row().apply { gravity=Gravity.CENTER_VERTICAL; background=panel(green); setPadding(dp(14),dp(10),dp(14),dp(10)) }
        fun metric(label: String,value: Int,icon: String,description: String): LinearLayout {
            val block=column()
            block.addView(text(label,11f).apply { setTextColor(Color.WHITE); setCompoundDrawablesRelativeWithIntrinsicBounds(glyph(icon,Color.WHITE,15),null,null,null); compoundDrawablePadding=dp(6) })
            block.addView(text(value.toString(),30f,true).apply { setTextColor(Color.WHITE); contentDescription=description })
            return block
        }
        summary.addView(metric("使用中",active,"leaf","使用中的物品 $active 件"),LinearLayout.LayoutParams(0,-2,1f))
        summary.addView(View(this).apply { setBackgroundColor(0x558CD3AB) },LinearLayout.LayoutParams(dp(1),dp(40)).apply { leftMargin=dp(12); rightMargin=dp(16) })
        val urgency=metric("即將＋已過期",attention,"clock","即將及已過期的使用中物品 $attention 件"); val urgentNumber=urgency.getChildAt(1); urgency.removeView(urgentNumber); val urgentActions=row(); urgentActions.addView(urgentNumber,LinearLayout.LayoutParams(0,-2,1f)); urgentActions.addView(iconButton("export","匯出快過期物品",Color.WHITE) { exportExpired() },LinearLayout.LayoutParams(dp(44),dp(44))); urgency.addView(urgentActions); summary.addView(urgency,LinearLayout.LayoutParams(0,-2,1f)); content.addView(summary,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(6); bottomMargin=dp(10) })
        val searchRow=row()
        val search=field("搜尋名稱或備註",filter.query).apply { textSize=14f; setPadding(dp(12),dp(10),dp(12),dp(10)); background=shape(paper,14,border); minHeight=dp(48); setCompoundDrawablesRelativeWithIntrinsicBounds(glyph("search",green,18),null,null,null); compoundDrawablePadding=dp(8) }
        searchRow.addView(search,LinearLayout.LayoutParams(0,dp(48),1f).apply { rightMargin=dp(6) }); searchRow.addView(iconButton("calendar","日期篩選",green) { dateFilter() }); content.addView(searchRow)
        val allTags=store.tags()
        filter=filter.copy(tags=filter.tags.intersect(allTags.map { it.id }))
        val categories=row().apply { setPadding(0,dp(10),0,dp(8)) }
        val categoryScroll=HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false; addView(categories) }
        content.addView(categoryScroll,LinearLayout.LayoutParams(-1,-2))
        val bar=row()
        val status=button(Rules.statuses[filter.status]) {}.apply {
            contentDescription="狀態篩選"; background=shape(Color.TRANSPARENT,0); setPadding(0,0,dp(8),0); gravity=Gravity.CENTER_VERTICAL or Gravity.START; textSize=13f
            setCompoundDrawablesRelativeWithIntrinsicBounds(glyph("filter",green,16),null,glyph("down",muted,14),null); compoundDrawablePadding=dp(6)
            setOnClickListener { PopupMenu(this@MainActivity,this).apply { Rules.statuses.forEachIndexed { i,label -> menu.add(0,i,0,label) }; setOnMenuItemClickListener { filter=filter.copy(status=it.itemId); home(); true }; show() } }
        }; bar.addView(status,LinearLayout.LayoutParams(-2,dp(44)))
        content.addView(bar)
        val cards=column()
        if(filter.from!=null || filter.to!=null) cards.addView(text("${filter.from?.let(Rules::roc) ?: "不限"} — ${filter.to?.let(Rules::roc) ?: "不限"}",11f).apply { setTextColor(muted) })
        val list=column(); cards.addView(list)
        content.addView(cards)
        root.addView(homeScroll,LinearLayout.LayoutParams(-1,0,1f))
        fun render() {
            list.removeAllViews(); val items=Rules.filter(store.items(),filter)
            if(items.isEmpty()) { list.addView(ImageView(this).apply { setImageResource(R.drawable.illustration_garden); importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },LinearLayout.LayoutParams(-1,dp(120))); list.addView(text("這裡空空的QQ",14f).apply { setTextColor(muted); gravity=Gravity.CENTER }) }
            items.forEach { item ->
                val days=Rules.remaining(item.expiry,today); val phase=Rules.expiryPhase(item.expiry,today)
                val stateColor=when(phase) { 2->expired; 1->amber; else->green }
                val stateFill=when(phase) { 2->Color.rgb(183,48,60); 1->amberFill; else->Color.rgb(237,246,239) }
                val fg=stateColor
                val entry=column().apply { background=panel(paper,border); setPadding(dp(12),dp(10),dp(12),dp(2)); isClickable=true; setOnClickListener { detail(item.id) }; contentDescription="${item.name}，${Rules.expiryText(item.expiry)}，查看資訊" }
                val main=row().apply { gravity=Gravity.TOP; isBaselineAligned=false }
                val tags=allTags.filter { it.id in item.tags }; val cover=tags.firstOrNull { it.id!=1L } ?: tags.firstOrNull()
                main.addView(ImageView(this).apply { background=shape(wash(cover?.color ?: green,.15f),12); setImageDrawable(glyph(cover?.icon ?: "日用品",cover?.color ?: green,23)); setPadding(dp(10),dp(10),dp(10),dp(10)); importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },LinearLayout.LayoutParams(dp(44),dp(44)).apply { rightMargin=dp(10); topMargin=dp(3) })
                val info=column()
                info.addView(text(item.name,16f,true).apply { setPadding(0,0,0,dp(5)) })
                info.addView(text(Rules.roc(item.expiry),10f).apply { setTextColor(muted); setCompoundDrawablesRelativeWithIntrinsicBounds(glyph("calendar",muted,12),null,null,null); compoundDrawablePadding=dp(4) })
                main.addView(info,LinearLayout.LayoutParams(0,-2,1f))
                val badgeColor=if(phase==2) Color.WHITE else stateColor
                val badge=column().apply { gravity=Gravity.CENTER; background=shape(stateFill,12); setPadding(dp(5),dp(5),dp(5),dp(5)); contentDescription=when(phase) { 2->"已過期"; 1->"即將過期"; else->"未過期" } }
                badge.addView(text(when(phase) { 2->"已過期"; 1->"即將過期"; else->"未過期" },9f).apply { setTextColor(badgeColor); gravity=Gravity.CENTER; setCompoundDrawablesRelativeWithIntrinsicBounds(glyph(when(phase) { 2->"alert"; 1->"clock"; else->"leaf" },badgeColor,11),null,null,null); compoundDrawablePadding=dp(3); setPadding(0,0,0,0) })
                badge.addView(text(if(days==0) "今" else kotlin.math.abs(days).toString(),if(kotlin.math.abs(days).toString().length>3) 18f else 27f).apply { setTextColor(badgeColor); gravity=Gravity.CENTER; setPadding(0,dp(2),0,0) })
                badge.addView(text(if(days<0) "天已過期" else if(days==0) "天到期" else "天後到期",9f).apply { setTextColor(badgeColor); gravity=Gravity.CENTER; setPadding(0,0,0,0) })
                main.addView(badge,LinearLayout.LayoutParams(dp(74),-2).apply { leftMargin=dp(8) }); entry.addView(main)
                val tagRow=row().apply { setPadding(0,dp(5),0,dp(5)) }
                tags.forEach { tag -> tagRow.addView(text(tag.name,10f).apply { setTextColor(ink); background=shape(wash(tag.color,.12f),6); setPadding(dp(6),dp(3),dp(6),dp(3)); setCompoundDrawablesRelativeWithIntrinsicBounds(glyph(tag.icon,tag.color,12),null,null,null); compoundDrawablePadding=dp(4) },LinearLayout.LayoutParams(-2,-2).apply { rightMargin=dp(5) }) }
                entry.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false; addView(tagRow) },LinearLayout.LayoutParams(-1,-2)); rule(entry)
                val actions=row()
                fun action(label: String,icon: String,color: Int,status: Int) { actions.addView(button(label) { changeStatus(item,status) }.apply { background=shape(paper,0); setTextColor(color); textSize=12f; minWidth=0; minimumWidth=0; setPadding(dp(4),dp(8),dp(4),dp(8)); setCompoundDrawablesRelativeWithIntrinsicBounds(glyph(icon,color,17),null,null,null); compoundDrawablePadding=dp(5) },LinearLayout.LayoutParams(0,dp(44),1f)) }
                if(item.status==0) { action("用完ㄌ","check",green,1); actions.addView(View(this).apply { setBackgroundColor(border) },LinearLayout.LayoutParams(dp(1),dp(16))); action("丟掉ㄌ","trash",expired,2) } else action("復原","restore",green,0)
                entry.addView(actions); list.addView(entry,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) })
            }
        }
        fun addCategory(chip: Button) {
            categories.addView(chip,LinearLayout.LayoutParams(-2,dp(44)).apply { rightMargin=dp(6) })
        }
        val all=button("全部") {}.apply { minWidth=0; minimumWidth=0 }
        addCategory(all)
        val tagChips=allTags.associateWith { tag ->
            tagChip(tag,tag.id in filter.tags) {}.also(::addCategory)
        }
        tagChips.entries.firstOrNull { it.key.id==revealTag }?.value?.let { chip ->
            categoryScroll.post { categoryScroll.scrollTo(chip.left,0) }
        }
        fun showAllSelection() {
            all.isSelected=filter.tags.isEmpty()
            all.background=shape(if(all.isSelected) green else surface,8)
            all.setTextColor(if(all.isSelected) Color.WHITE else ink)
        }
        showAllSelection()
        all.setOnClickListener {
            filter=filter.copy(tags=emptySet())
            tagChips.forEach { (tag,chip) -> showTagSelection(chip,tag,false) }
            showAllSelection()
            render()
        }
        tagChips.forEach { (tag,chip) ->
            chip.setOnClickListener {
                filter=filter.toggleTag(tag.id)
                showTagSelection(chip,tag,tag.id in filter.tags)
                showAllSelection()
                render()
            }
        }
        search.addTextChangedListener(object: TextWatcher { override fun beforeTextChanged(s: CharSequence?,start: Int,count: Int,after: Int) {}; override fun onTextChanged(s: CharSequence?,start: Int,before: Int,count: Int) { filter=filter.copy(query=s.toString()); render() }; override fun afterTextChanged(s: Editable?) {} }); render()
        val nav=row().apply { setPadding(0,dp(8),0,0); gravity=Gravity.CENTER }
        nav.addView(button("新增物品") { edit(null) }.apply { setTextColor(Color.WHITE); background=shape(green,14); setCompoundDrawablesRelativeWithIntrinsicBounds(glyph("plus",Color.WHITE,20),null,null,null); compoundDrawablePadding=dp(8) },LinearLayout.LayoutParams(-1,dp(48))); root.addView(nav)
    }
    private fun exportExpired() {
        val exported=Rules.attentionExport(store.items())
        val body=column().apply { setPadding(dp(24),dp(18),dp(24),dp(8)); setBackgroundColor(paper) }
        val header=row()
        header.addView(text("快過期ㄉ東東",21f,true),LinearLayout.LayoutParams(0,-2,1f))
        header.addView(iconButton("copy","複製快過期物列表",green) {
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("快過期ㄉ東東",exported))
                toast("已複製快過期物列表")
        }.apply { isEnabled=exported.isNotEmpty(); alpha=if(isEnabled) 1f else .4f })
        body.addView(header)
        val list=text(exported.ifEmpty { "目前沒有即將或已過期物品" },14f).apply { setTextIsSelectable(true); setLineSpacing(dp(8).toFloat(),1f) }
        body.addView(ScrollView(this).apply { addView(list) },LinearLayout.LayoutParams(-1,dp(minOf((exported.lines().size*48).coerceIn(80,300),resources.configuration.screenHeightDp/2))))
        AlertDialog.Builder(this).setView(body).setPositiveButton("關閉",null).show().window?.apply { setBackgroundDrawable(shape(paper,32)); setGravity(Gravity.BOTTOM); setLayout(-1,-2); setDimAmount(.2f) }
    }
    private fun changeStatus(item: Stuff,status: Int) { store.status(item.id,status); toast(when(status) {1->"用完${item.name}了";2->"丟掉${item.name}了";else->"${item.name}已復原"}); Reminders.refresh(this); home() }
    private fun pickDate(initial: String, done: (String)->Unit) {
        val cal=Rules.calendar(initial)
        val dialog=Dialog(this); val box=column().apply { setPadding(dp(20),dp(16),dp(20),dp(16)) }
        box.addView(text("選擇日期",20f,true))
        val r=row()
        val year=NumberPicker(this).apply { minValue=1; maxValue=289; value=cal.get(java.util.Calendar.YEAR)-1911; wrapSelectorWheel=false }
        val month=NumberPicker(this).apply { minValue=1; maxValue=12; value=cal.get(java.util.Calendar.MONTH)+1 }
        val day=NumberPicker(this).apply { minValue=1; maxValue=31; value=cal.get(java.util.Calendar.DAY_OF_MONTH) }
        fun updateDays() { val c=java.util.GregorianCalendar(year.value+1911,month.value-1,1); day.maxValue=c.getActualMaximum(java.util.Calendar.DAY_OF_MONTH) }
        year.setOnValueChangedListener { _,_,_->updateDays() }; month.setOnValueChangedListener { _,_,_->updateDays() }; updateDays()
        listOf(year to "年",month to "月",day to "日").forEach { (picker,label) -> val c=column(); c.addView(text(label,12f).apply { setTextColor(muted); gravity=Gravity.CENTER }); c.addView(picker); r.addView(c,LinearLayout.LayoutParams(0,-2,1f)) }; box.addView(r)
        val actions=row(); actions.addView(button("取消") { dialog.dismiss() },LinearLayout.LayoutParams(0,dp(48),1f).apply { rightMargin=dp(12) })
        actions.addView(button("選擇") { year.clearFocus(); month.clearFocus(); day.clearFocus(); done(Rules.date(year.value+1911,month.value,day.value)); dialog.dismiss() },LinearLayout.LayoutParams(0,dp(48),1f)); box.addView(actions)
        dialog.setContentView(box); dialog.show(); dialog.window?.apply { setBackgroundDrawable(shape(paper,32)); setGravity(Gravity.CENTER); setLayout(dp(minOf(360,resources.configuration.screenWidthDp-32)),-2); setDimAmount(.25f) }
    }
    private fun dateFilter() {
        var from=filter.from; var to=filter.to
        val body=column().apply { setPadding(dp(20),dp(16),dp(20),dp(12)) }
        val heading=text("日期篩選",20f,true).apply { setCompoundDrawablesRelativeWithIntrinsicBounds(glyph("calendar",green,22),null,null,null); compoundDrawablePadding=dp(10) }; body.addView(heading)
        val a=button("") {}.apply { contentDescription="篩選起日"; background=shape(surface,12,border); textSize=17f }
        val b=button("") {}.apply { contentDescription="篩選迄日"; background=shape(surface,12,border); textSize=17f }
        fun labels() { a.text=from?.let(Rules::roc) ?: "不限"; b.text=to?.let(Rules::roc) ?: "不限" }
        fun dateRow(label: String,view: Button,clear: ()->Unit) { val r=row(); r.addView(text(label,12f).apply { setTextColor(muted) },LinearLayout.LayoutParams(dp(28),-2)); r.addView(view,LinearLayout.LayoutParams(0,dp(52),1f)); r.addView(iconButton("close","清除${if(label=="從") "起日" else "迄日"}",muted,clear)); body.addView(r,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) }) }
        a.setOnClickListener { pickDate(from ?: Rules.today()) { from=it; labels() } }; b.setOnClickListener { pickDate(to ?: Rules.today()) { to=it; labels() } }
        dateRow("從",a) { from=null; labels() }; dateRow("至",b) { to=null; labels() }; labels()
        val error=text("",12f).apply { setTextColor(rust); visibility=View.GONE }; body.addView(error)
        val dialog=AlertDialog.Builder(this).setView(body).setNegativeButton("取消",null).setNeutralButton("清除") { _,_->filter=filter.copy(from=null,to=null); home() }.setPositiveButton("套用",null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(from!=null && to!=null && from!!>to!!) { error.text="起日不可晚於迄日"; error.visibility=View.VISIBLE }
            else { filter=filter.copy(from=from,to=to); dialog.dismiss(); home() }
        } }
        dialog.show(); dialog.window?.apply { setBackgroundDrawable(shape(paper,20)); setLayout(dp(minOf(360,resources.configuration.screenWidthDp-32)),-2); setDimAmount(.25f) }
    }
    private fun detail(id: Long) {
        val item=store.items().find { it.id==id } ?: return home(); opened=id
        val body=start("detail","物品資訊")
        headerBar.addView(iconButton("edit","編輯",muted) { edit(item) }); headerBar.addView(iconButton("trash","刪除",rust) { deleteItem(item) })
        val tags=store.tags().filter { it.id in item.tags }; val color=(tags.firstOrNull { it.id!=1L } ?: tags.firstOrNull())?.color ?: green
        val date=item.expiry.split('-'); val days=Rules.remaining(item.expiry)
        val portrait=row().apply { gravity=Gravity.CENTER_VERTICAL; setPadding(0,dp(20),0,dp(24)) }
        val stamp=column().apply { gravity=Gravity.CENTER; background=panel(paper,border); setPadding(dp(10),dp(16),dp(10),dp(16)) }
        stamp.addView(text("${date[0].toInt()-1911} / ${date[1]}",11f).apply { gravity=Gravity.CENTER; setTextColor(muted) })
        stamp.addView(text(date[2],48f).apply { typeface=Typeface.create("serif",Typeface.NORMAL); gravity=Gravity.CENTER })
        portrait.addView(stamp,LinearLayout.LayoutParams(dp(104),-2).apply { rightMargin=dp(20) })
        val title=column(); title.addView(text(item.name,27f,false)); title.addView(text(Rules.expiryText(item.expiry),13f).apply { setTextColor(if(days<0) rust else muted) }); portrait.addView(title,LinearLayout.LayoutParams(0,-2,1f)); body.addView(portrait)
        body.addView(chips(tags) { tag ->
            button(tag.name) {
                filter=filter.searchByTag(tag.id)
                home(revealTag=tag.id)
            }.apply {
                textSize=12f
                setPadding(dp(10),dp(7),dp(10),dp(7))
                setCompoundDrawablesRelativeWithIntrinsicBounds(glyph(tag.icon,tag.color,16),null,glyph("search",green,15),null)
                compoundDrawablePadding=dp(6)
                contentDescription="搜尋標籤 ${tag.name}"
            }
        })
        spacer(body,24); rule(body)
        val state=row(); state.addView(text("狀態",12f).apply { setTextColor(muted) },LinearLayout.LayoutParams(0,-2,1f)); state.addView(text(Rules.statuses[item.status],15f)); body.addView(state)
        val created=row(); created.addView(text("建立日期",12f).apply { setTextColor(muted) },LinearLayout.LayoutParams(0,-2,1f)); created.addView(text(Rules.roc(item.created),15f)); body.addView(created)
        val expiry=row(); expiry.addView(text("有效期限",12f).apply { setTextColor(muted) },LinearLayout.LayoutParams(0,-2,1f)); expiry.addView(text(Rules.roc(item.expiry),15f)); body.addView(expiry)
        spacer(body,14); rule(body)
        if(item.note.isNotBlank()) { section(body,"備註"); body.addView(text(item.note,17f).apply { setLineSpacing(dp(5).toFloat(),1f) }) }
        section(body,"提醒"); body.addView(text(if(item.reminder) "${Rules.offsetNames[Rules.offsets.indexOf(item.days)]} · ${time(item.minute)}" else "未開啟",16f))
        if(!store.enabled) body.addView(text("全域通知已暫停",12f).apply { setTextColor(muted) })
    }
    private fun deleteItem(item: Stuff) { confirm("確定刪除「${item.name}」？此操作無法復原。","刪除") {
        store.deleteItem(item.id); getSystemService(NotificationManager::class.java).cancel(item.id.toInt()); Reminders.refresh(this); toast("刪除成功"); home()
    } }
    private fun edit(item: Stuff?,draft: Bundle?=null) {
        opened=item?.id ?: 0
        val body=start("edit",if(item==null) "新增物品" else "編輯物品") { navigateBack() }
        section(body,"物品名稱"); val name=field("物品名稱",draft?.getString("name") ?: item?.name ?: "").apply { textSize=20f }; body.addView(name)
        var expiry=draft?.getString("expiry") ?: item?.expiry ?: Rules.today()
        section(body,"有效期限")
        val date=button(Rules.roc(expiry)) {}.apply { contentDescription="有效期限"; textSize=20f; background=shape(surface,8,border); setCompoundDrawablesRelativeWithIntrinsicBounds(glyph("calendar",ink,20),null,null,null); compoundDrawablePadding=dp(18); gravity=Gravity.CENTER_VERTICAL or Gravity.START; layoutParams=LinearLayout.LayoutParams(-1,dp(64)).apply { topMargin=dp(8); bottomMargin=dp(12) } }
        date.setOnClickListener { pickDate(expiry) { expiry=it; date.text=Rules.roc(it) } }; body.addView(date)
        section(body,"分類")
        val selected=(draft?.getLongArray("tags")?.toSet() ?: item?.tags ?: setOf(1L)).toMutableSet()
        val tagArea=column(); body.addView(tagArea)
        fun drawTags() {
            tagArea.removeAllViews()
            tagArea.addView(chips(store.tags()) { tag ->
                tagChip(tag,tag.id in selected) {
                    if(!selected.add(tag.id)) selected.remove(tag.id)
                    drawTags()
                }
            })
        }
        drawTags()
        section(body,"備註"); val note=field("備註",draft?.getString("note") ?: item?.note ?: "",true); body.addView(note)
        val enabled=Switch(this).apply { text="到期提醒"; contentDescription="開啟此物品提醒"; isChecked=draft?.getBoolean("reminder") ?: item?.reminder ?: false; isEnabled=store.enabled }; styleSwitch(enabled); body.addView(enabled)
        var days=draft?.getInt("days") ?: item?.days ?: store.setting("days").toInt()
        // Time is immutable in an item form. Existing items retain their snapshot;
        // a new item inherits the app default without exposing a time control.
        val minute=item?.minute ?: draft?.getInt("minute") ?: store.setting("minute").toInt()
        val dates=offsetPicker(days) { days=it }; body.addView(dates)
        fun enabledUi() { val active=store.enabled && enabled.isChecked; enableTree(dates,active); dates.alpha=if(active) 1f else .4f }
        enabled.setOnCheckedChangeListener { _,_->enabledUi() }; enabledUi()
        if(!store.enabled) body.addView(text("全域通知已暫停",12f).apply { setTextColor(muted) })
        pinAction(if(item==null) "新增" else "儲存",if(item!=null) iconButton("trash","刪除",rust) { deleteItem(item) } else null) { saveAction {
            require(name.text.isNotBlank()) { "請輸入物品名稱" }
            val next=Stuff(item?.id ?: 0,name.text.toString(),expiry,item?.created ?: Rules.today(),item?.status ?: 0,note.text.toString(),enabled.isChecked,days,minute,selected)
            val id=store.save(next); toast(if(item==null) "成功新增物品" else "修改成功")
            if(enabled.isChecked && store.enabled) requestNotifications(); detail(id)
        } }
        captureDraft={ Bundle().apply { putString("name",name.text.toString()); putString("expiry",expiry); putString("note",note.text.toString()); putBoolean("reminder",enabled.isChecked); putInt("days",days); putInt("minute",minute); putLongArray("tags",selected.toLongArray()) } }
    }
    private fun settingsMenu() {
        val body=start("settings","設定")
        fun entry(label: String,detail: String,icon: String,action: ()->Unit) {
            val line=row().apply { background=panel(paper,border); setPadding(dp(14),dp(14),dp(12),dp(14)); contentDescription=label; isClickable=true; setOnClickListener { action() } }
            line.addView(ImageView(this).apply { background=shape(AtelierPalette.mint,12); setImageDrawable(glyph(icon,green,24)); setPadding(dp(11),dp(11),dp(11),dp(11)) },LinearLayout.LayoutParams(dp(46),dp(46)))
            val words=column(); words.addView(text(label,16f,true)); words.addView(text(detail,11f).apply { setTextColor(muted) }); line.addView(words,LinearLayout.LayoutParams(0,-2,1f).apply { leftMargin=dp(12) }); line.addView(ImageView(this).apply { setImageDrawable(glyph("arrow",green,18)) },LinearLayout.LayoutParams(dp(24),dp(36)))
            body.addView(line,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) })
        }
        entry("標籤管理","${store.tags().size} 個標籤","標籤") { tagsPage() }; entry("通知管理",if(store.enabled) "通知已開啟" else "通知已暫停","bell") { notifications() }
        entry("匯出 MCP 資料","全部物品與標籤 · JSON","export") { exportMcpData() }
    }
    private fun exportMcpData() {
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type="application/json"; putExtra(Intent.EXTRA_TITLE,"items.json")
            },2001)
        } catch(_: ActivityNotFoundException) { toast("找不到檔案儲存工具") }
    }
    @Deprecated("Platform Activity result compatibility")
    override fun onActivityResult(requestCode: Int,resultCode: Int,data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=2001 || resultCode!=RESULT_OK) return
        val uri=data?.data ?: return toast("未取得儲存位置，請重試")
        val context=applicationContext
        toast("正在匯出 MCP 資料…")
        Thread({
            val success=runCatching {
                val json=Store(context).use { source ->
                    val db=source.readableDatabase
                    db.beginTransaction()
                    try { McpSnapshot.json(source.items(),source.tags()) } finally { db.endTransaction() }
                }
                val stream=context.contentResolver.openOutputStream(uri,"wt") ?: error("無法寫入檔案")
                stream.bufferedWriter(Charsets.UTF_8).use { it.write(json) }
            }.isSuccess
            runOnUiThread { if(!isDestroyed) toast(if(success) "MCP 資料已匯出" else "匯出失敗，請重試或選擇其他位置") }
        },"mcp-snapshot-export").start()
    }
    private fun time(minute: Int)="%02d:%02d".format(minute/60,minute%60)
    private fun notifications(draft: Bundle?=null) {
        val body=start("notifications","通知管理") { settingsMenu() }
        val enabled=Switch(this).apply { text="允許通知"; isChecked=draft?.getBoolean("enabled") ?: store.enabled }; styleSwitch(enabled); body.addView(enabled); rule(body)
        var days=draft?.getInt("days") ?: store.setting("days").toInt(); var minute=draft?.getInt("minute") ?: store.setting("minute").toInt()
        section(body,"預設通知時間")
        val clock=button(time(minute)) {}.apply { contentDescription="預設提醒時間"; textSize=34f; background=shape(AtelierPalette.mint,14); setPadding(0,dp(8),0,dp(8)); layoutParams=LinearLayout.LayoutParams(-1,dp(72)); gravity=Gravity.CENTER }
        clock.setOnClickListener { TimePickerDialog(this,{_,h,m -> minute=h*60+m; clock.text=time(minute)},minute/60,minute%60,true).show() }; body.addView(clock); rule(body)
        section(body,"預設通知日期")
        val dates=offsetPicker(days) { days=it }; body.addView(dates)
        body.addView(text("套用於新增物品",12f).apply { setTextColor(muted); setPadding(0,dp(16),0,0) })
        fun update() { enableTree(dates,enabled.isChecked); clock.isEnabled=enabled.isChecked; dates.alpha=if(enabled.isChecked) 1f else .4f; clock.alpha=dates.alpha }; update(); enabled.setOnCheckedChangeListener { _,_->update() }
        pinAction("儲存") { store.settings(enabled.isChecked,days,minute); Reminders.refresh(this); if(enabled.isChecked) requestNotifications(); toast("設定已儲存"); settingsMenu() }
        captureDraft={ Bundle().apply { putBoolean("enabled",enabled.isChecked); putInt("days",days); putInt("minute",minute) } }
    }
    private fun requestNotifications() { if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),100) }
    override fun onRequestPermissionsResult(requestCode: Int,permissions: Array<out String>,results: IntArray) { super.onRequestPermissionsResult(requestCode,permissions,results); Reminders.refresh(this) }
    private fun tagsPage() {
        start("tags","標籤管理") { leaveTags() }
        root.removeView(pageScroll)
        headerBar.addView(iconButton("plus","新增標籤") { tagDraft=tagOrder?.orderedIds?.toLongArray(); tagEditor(null) })
        root.addView(text("長按拖曳 · 點選握把可逐格移動",12f).apply { setTextColor(muted); setPadding(dp(4),dp(14),0,dp(10)) })
        val saved=store.tags(); tagSavedIds=saved.map { it.id }
        val byId=saved.associateBy { it.id }
        val draft=(tagDraft?.toList() ?: tagSavedIds).filter { it in byId }.distinct()
        val ordered=(draft+tagSavedIds.filter { it !in draft }).map { byId.getValue(it) }
        val footer=row().apply { setPadding(0,dp(8),0,dp(4)) }
        val save=button("儲存排序") {
            tagOrder?.let { store.reorder(it.orderedIds) }; tagDraft=null; toast("排序已儲存"); tagsPage()
        }
        fun updateState() {
            val dirty=tagOrder?.orderedIds!=tagSavedIds
            save.isEnabled=dirty; save.alpha=if(dirty) 1f else .4f
        }
        val list=TagOrderView(this,ordered,{ tag -> tagDraft=tagOrder?.orderedIds?.toLongArray(); tagEditor(tag) }) {
            tagDraft=tagOrder?.orderedIds?.toLongArray(); updateState()
        }
        tagOrder=list; root.addView(list,LinearLayout.LayoutParams(-1,0,1f)); updateState()
        footer.addView(iconButton("restore","復原排序",muted) { tagDraft=null; tagsPage() })
        footer.addView(View(this),LinearLayout.LayoutParams(0,1,1f)); footer.addView(save,LinearLayout.LayoutParams(dp(132),dp(48))); root.addView(footer)
    }
    private fun leaveTags() {
        if(tagOrder?.orderedIds!=tagSavedIds) confirm("放棄尚未儲存的排序？") { tagDraft=null; settingsMenu() }
        else { tagDraft=null; settingsMenu() }
    }
    private fun tagEditor(tag: Tag?,draft: Bundle?=null) {
        opened=tag?.id ?: 0
        val body=start("tagEdit",if(tag==null) "新增標籤" else "編輯標籤") { tagsPage() }
        val name=field("標籤名稱",draft?.getString("name") ?: tag?.name ?: ""); body.addView(name)
        var icon=draft?.getString("icon") ?: tag?.icon ?: "標籤"; var color=draft?.getInt("color") ?: tag?.color ?: Color.parseColor(colors[0].second)
        val preview=row().apply { setPadding(0,dp(20),0,dp(24)) }
        val mark=ImageView(this); preview.addView(mark,LinearLayout.LayoutParams(dp(76),dp(76)).apply { rightMargin=dp(18) })
        val sample=text("",23f); preview.addView(sample,LinearLayout.LayoutParams(0,-2,1f)); body.addView(preview)
        fun updatePreview() { sample.text=name.text.toString().ifBlank { "標籤" }; mark.background=shape(wash(color,.55f),38); mark.setPadding(dp(21),dp(21),dp(21),dp(21)); mark.setImageDrawable(glyph(icon,ink,34)) }
        val tabs=row(); body.addView(tabs)
        val iconArea=column(); val swatches=column(); body.addView(iconArea); body.addView(swatches)
        val colorTab=button("顏色 · 25") {}; val iconTab=button("圖示 · 25") {}
        fun selectTab(showIcons: Boolean) {
            iconArea.visibility=if(showIcons) View.VISIBLE else View.GONE; swatches.visibility=if(showIcons) View.GONE else View.VISIBLE
            listOf(colorTab to !showIcons,iconTab to showIcons).forEach { (view,selected) ->
                view.background=android.graphics.drawable.LayerDrawable(arrayOf(shape(paper,0),shape(if(selected) green else border,0))).apply { setLayerHeight(1,dp(if(selected) 2 else 1)); setLayerGravity(1,Gravity.BOTTOM) }
                view.setTextColor(if(selected) ink else muted); view.isSelected=selected
            }
        }
        colorTab.setOnClickListener { selectTab(false) }; iconTab.setOnClickListener { selectTab(true) }
        tabs.addView(colorTab,LinearLayout.LayoutParams(0,dp(48),1f).apply { rightMargin=dp(12) }); tabs.addView(iconTab,LinearLayout.LayoutParams(0,dp(48),1f))
        fun cell(r: LinearLayout,view: View) { val frame=FrameLayout(this); frame.addView(view,FrameLayout.LayoutParams(dp(48),dp(48),Gravity.CENTER)); r.addView(frame,LinearLayout.LayoutParams(0,dp(60),1f)) }
        fun drawIcons() {
            iconArea.removeAllViews(); spacer(iconArea,14)
            icons.chunked(5).forEach { group -> val r=row(); group.forEach { choice -> cell(r,iconButton(choice,"圖示 $choice",ink) { icon=choice; updatePreview(); drawIcons() }.apply { background=shape(if(icon==choice) wash(color,.5f) else paper,24,if(icon==choice) pigment(color) else border); isSelected=icon==choice }) }; iconArea.addView(r) }
        }; drawIcons()
        fun drawColors() {
            swatches.removeAllViews(); spacer(swatches,14)
            colors.chunked(5).forEach { group -> val r=row(); group.forEach { (label,hex) -> val c=Color.parseColor(hex)
                cell(r,iconButton("check","顏色 $label",ink) { color=c; updatePreview(); drawColors(); drawIcons() }.apply { setImageDrawable(if(color==c) glyph("check",if(TagStyles.lightText(c)) Color.WHITE else ink,20) else null); background=shape(c,24,border); isSelected=color==c })
            }; swatches.addView(r) }
        }; drawColors(); updatePreview(); selectTab(false)
        name.addTextChangedListener(object: TextWatcher { override fun beforeTextChanged(s: CharSequence?,start: Int,count: Int,after: Int) {}; override fun onTextChanged(s: CharSequence?,start: Int,before: Int,count: Int) { updatePreview() }; override fun afterTextChanged(s: Editable?) {} })
        pinAction(if(tag==null) "新增" else "儲存",if(tag!=null) iconButton("trash","刪除",rust) { confirm("刪除「${tag.name}」？沒有其他標籤的物品會改為「其他」。","刪除") { store.deleteTag(tag.id); toast("刪除成功"); tagsPage() } } else null) {
            attempt { store.saveTag(tag?.id,name.text.toString(),icon,color); toast(if(tag==null) "成功新增標籤" else "修改成功"); tagsPage() }
        }
        captureDraft={ Bundle().apply { putString("name",name.text.toString()); putString("icon",icon); putInt("color",color) } }
    }
}


object AtelierPalette {
    val paper=Color.rgb(255,255,255)
    val surface=Color.rgb(239,247,241)
    val ink=Color.rgb(36,77,57)
    val muted=Color.rgb(96,123,108)
    val sage=Color.rgb(47,117,84)
    val mint=Color.rgb(220,238,225)
    val rose=Color.rgb(182,140,135)
    val line=Color.rgb(211,230,217)
    fun mix(color: Int,base: Int,amount: Float): Int=Color.rgb(
        (Color.red(base)+(Color.red(color)-Color.red(base))*amount).toInt(),
        (Color.green(base)+(Color.green(color)-Color.green(base))*amount).toInt(),
        (Color.blue(base)+(Color.blue(color)-Color.blue(base))*amount).toInt())
    fun pigment(color: Int)=color
    fun tint(color: Int,amount: Float=.17f)=mix(pigment(color),paper,amount)
}


class GreenPanelDrawable(private val density: Float,private val fill: Int,private val edge: Int?=null,private val divider: Boolean=false) : Drawable() {
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun setAlpha(alpha: Int) { pen.alpha=alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { pen.colorFilter=filter; invalidateSelf() }
    @Deprecated("Drawable compatibility") override fun getOpacity()=PixelFormat.TRANSLUCENT
    override fun draw(canvas: Canvas) {
        canvas.save(); canvas.translate(bounds.left.toFloat(),bounds.top.toFloat()); canvas.scale(density,density)
        val w=bounds.width()/density; val h=bounds.height()/density
        pen.style=Paint.Style.FILL; pen.color=fill
        if(!divider) {
            canvas.drawRoundRect(0f,0f,w,h,16f,16f,pen)
            val clip=Path().apply { addRoundRect(0f,0f,w,h,16f,16f,Path.Direction.CW) }; canvas.clipPath(clip)
            if(edge!=null) { pen.style=Paint.Style.STROKE; pen.strokeWidth=.7f; pen.color=edge; canvas.drawRoundRect(.5f,.5f,w-.5f,h-.5f,16f,16f,pen) }
            else { pen.style=Paint.Style.STROKE; pen.strokeWidth=12f; pen.color=0x148ED5AB; canvas.drawCircle(w+8f,h+8f,64f,pen); canvas.drawCircle(w+8f,h+8f,88f,pen) }
        } else { pen.style=Paint.Style.STROKE; pen.strokeWidth=.6f; pen.color=Color.rgb(220,234,224); canvas.drawLine(0f,h/2,w,h/2,pen) }
        canvas.restore()
    }
}


class LineIcon(private val name: String, color: Int, private val size: Int) : Drawable() {
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color=color; style=Paint.Style.STROKE; strokeWidth=1.45f; strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND }
    override fun getIntrinsicWidth()=size
    override fun getIntrinsicHeight()=size
    override fun setAlpha(alpha: Int) { pen.alpha=alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { pen.colorFilter=filter; invalidateSelf() }
    @Deprecated("Drawable compatibility") override fun getOpacity()=PixelFormat.TRANSLUCENT
    override fun draw(canvas: Canvas) {
        canvas.save(); canvas.translate(bounds.left.toFloat(),bounds.top.toFloat()); canvas.scale(bounds.width()/24f,bounds.height()/24f)
        fun line(x: Float,y: Float,a: Float,b: Float)=canvas.drawLine(x,y,a,b,pen)
        fun path(vararg points: Float) { val p=Path(); p.moveTo(points[0],points[1]); for(i in 2 until points.size step 2) p.lineTo(points[i],points[i+1]); canvas.drawPath(p,pen) }
        fun rect(l: Float,t: Float,r: Float,b: Float,radius: Float=2f)=canvas.drawRoundRect(l,t,r,b,radius,radius,pen)
        fun circle(x: Float,y: Float,r: Float)=canvas.drawCircle(x,y,r,pen)
        when(name) {
            "crest" -> { path(12f,1f,22f,7f,22f,17f,12f,23f,2f,17f,2f,7f,12f,1f); path(8f,7f,16f,7f,16f,9f,8f,15f,8f,17f,16f,17f); line(12f,10f,12f,14f) }
            "leaf" -> { path(5f,19f,13f,11f); val p=Path(); p.moveTo(5f,17f); p.cubicTo(1f,7f,12f,3f,21f,3f); p.cubicTo(20f,13f,17f,22f,7f,19f); canvas.drawPath(p,pen) }
            "alert" -> { path(12f,3f,22f,21f,2f,21f,12f,3f); line(12f,9f,12f,14f); circle(12f,17.5f,.5f) }
            "filter" -> { line(4f,6f,20f,6f); line(7f,12f,17f,12f); line(10f,18f,14f,18f) }
            "plus" -> { line(12f,5f,12f,19f); line(5f,12f,19f,12f) }
            "search" -> { circle(10.5f,10.5f,6f); line(15f,15f,20f,20f) }
            "settings" -> { line(4f,7f,20f,7f); line(4f,17f,20f,17f); circle(9f,7f,2.5f); circle(16f,17f,2.5f) }
            "export" -> { path(8f,8f,12f,4f,16f,8f); line(12f,4f,12f,15f); path(5f,14f,5f,20f,19f,20f,19f,14f) }
            "calendar" -> { rect(4f,5f,20f,21f); line(4f,10f,20f,10f); line(8f,3f,8f,7f); line(16f,3f,16f,7f); line(8f,14f,10f,14f); line(14f,14f,16f,14f) }
            "back" -> { path(13f,5f,6f,12f,13f,19f); line(6f,12f,21f,12f) }
            "check" -> path(5f,12f,10f,17f,19f,7f)
            "trash" -> { path(6f,8f,7f,21f,17f,21f,18f,8f); line(4f,5f,20f,5f); rect(9f,2f,15f,5f,1f); line(10f,10f,10f,17f); line(14f,10f,14f,17f) }
            "edit" -> { path(4f,20f,5f,15f,17f,3f,21f,7f,9f,19f,4f,20f); line(14f,6f,18f,10f) }
            "restore" -> { canvas.drawArc(5f,5f,20f,20f,-140f,290f,false,pen); path(4f,4f,4f,10f,10f,10f) }
            "copy" -> { rect(8f,7f,20f,21f); path(16f,3f,4f,3f,4f,17f) }
            "clock" -> { circle(12f,12f,8.5f); path(12f,7f,12f,12f,16f,14f) }
            "bell" -> { path(4f,17f,6f,14f,6f,9f); canvas.drawArc(6f,3f,18f,15f,180f,180f,false,pen); path(18f,9f,18f,14f,20f,17f,4f,17f); canvas.drawArc(9f,17f,15f,22f,0f,180f,false,pen) }
            "drag" -> { line(7f,8f,17f,8f); line(7f,12f,17f,12f); line(7f,16f,17f,16f) }
            "arrow" -> path(9f,6f,15f,12f,9f,18f)
            "down" -> path(6f,9f,12f,15f,18f,9f)
            "more" -> { circle(5f,12f,.7f); circle(12f,12f,.7f); circle(19f,12f,.7f) }
            "close" -> { line(6f,6f,18f,18f); line(18f,6f,6f,18f) }
            "糖果" -> { rect(7f,7f,17f,17f,4f); path(7f,9f,3f,6f,3f,14f,7f,15f); path(17f,9f,21f,6f,21f,14f,17f,15f) }
            "飲料" -> { path(6f,8f,8f,21f,16f,21f,18f,8f,6f,8f); path(12f,13f,14f,3f,19f,3f) }
            "餅乾" -> { circle(12f,12f,8f); circle(9f,9f,.8f); circle(15f,11f,.8f); circle(11f,16f,.8f) }
            "冰箱" -> { rect(5f,3f,19f,21f); line(5f,10f,19f,10f); line(8f,6f,8f,8f); line(8f,13f,8f,17f) }
            "水果" -> { canvas.drawOval(5f,8f,19f,21f,pen); path(12f,9f,12f,5f,16f,3f); canvas.drawOval(7f,3f,12f,7f,pen) }
            "藥品" -> { rect(4f,7f,20f,17f,5f); line(12f,7f,12f,17f) }
            "保養" -> { rect(7f,7f,17f,21f); rect(9f,3f,15f,7f,1f); line(10f,12f,14f,12f) }
            "日用品" -> { path(4f,10f,12f,3f,20f,10f,20f,21f,4f,21f,4f,10f); rect(10f,14f,14f,21f,0f) }
            "蔬菜" -> { canvas.drawOval(7f,3f,18f,18f,pen); path(5f,21f,12f,11f,15f,7f); line(10f,14f,15f,14f) }
            "肉類" -> { canvas.drawOval(4f,5f,20f,19f,pen); canvas.drawOval(8f,8f,16f,16f,pen); line(5f,9f,8f,10f) }
            "魚類" -> { canvas.drawOval(3f,7f,17f,17f,pen); path(17f,12f,22f,7f,22f,17f,17f,12f); circle(7f,11f,.6f); path(11f,7f,13f,4f,15f,8f) }
            "雞蛋" -> { val p=Path(); p.moveTo(12f,3f); p.cubicTo(5f,3f,1f,21f,12f,21f); p.cubicTo(23f,21f,19f,3f,12f,3f); canvas.drawPath(p,pen) }
            "麵包" -> { val p=Path(); p.moveTo(6f,11f); p.cubicTo(-1f,7f,6f,1f,12f,4f); p.cubicTo(18f,1f,25f,7f,18f,11f); p.lineTo(18f,21f); p.lineTo(6f,21f); p.close(); canvas.drawPath(p,pen); line(9f,9f,9f,14f); line(14f,9f,14f,14f) }
            "乳製品" -> { path(7f,3f,15f,3f,19f,9f,19f,21f,5f,21f,5f,9f,7f,3f); path(7f,3f,11f,9f,19f,9f); line(11f,9f,11f,21f) }
            "咖啡" -> { path(4f,8f,4f,16f,6f,19f,14f,19f,16f,16f,16f,8f,4f,8f); canvas.drawArc(13f,8f,22f,15f,-90f,180f,false,pen); line(3f,22f,18f,22f); line(7f,3f,7f,5f); line(12f,2f,12f,5f) }
            "茶葉" -> { val p=Path(); p.moveTo(4f,20f); p.cubicTo(2f,8f,10f,3f,21f,3f); p.cubicTo(21f,14f,14f,22f,4f,20f); canvas.drawPath(p,pen); path(4f,20f,16f,8f); line(10f,14f,10f,8f) }
            "罐頭" -> { canvas.drawOval(5f,3f,19f,8f,pen); path(5f,6f,5f,19f); path(19f,6f,19f,19f); canvas.drawArc(5f,16f,19f,22f,0f,180f,false,pen); line(8f,12f,16f,12f); line(8f,15f,16f,15f) }
            "調味料" -> { rect(8f,2f,16f,6f,1f); path(8f,6f,8f,10f,5f,14f,5f,21f,19f,21f,19f,14f,16f,10f,16f,6f); line(9f,16f,15f,16f) }
            "冷凍" -> { line(12f,2f,12f,22f); line(3.3f,7f,20.7f,17f); line(3.3f,17f,20.7f,7f); path(9f,4f,12f,7f,15f,4f); path(9f,20f,12f,17f,15f,20f); path(3f,11f,7f,10f,7f,6f); path(17f,18f,17f,14f,21f,13f) }
            "清潔" -> { path(7f,3f,17f,3f,17f,7f,13f,7f,13f,10f,18f,15f,18f,21f,5f,21f,5f,15f,9f,10f,9f,7f,7f,7f,7f,3f); line(17f,4f,21f,4f); line(18f,8f,21f,10f) }
            "衣物" -> path(8f,3f,4f,5f,1f,10f,5f,12f,6f,9f,6f,21f,18f,21f,18f,9f,19f,12f,23f,10f,20f,5f,16f,3f,14f,6f,10f,6f,8f,3f)
            "寵物" -> { canvas.drawOval(6f,12f,18f,21f,pen); canvas.drawOval(3f,7f,7f,12f,pen); canvas.drawOval(8f,3f,11f,9f,pen); canvas.drawOval(14f,3f,17f,9f,pen); canvas.drawOval(18f,7f,22f,12f,pen) }
            "文具" -> { path(5f,18f,6f,13f,16f,3f,21f,8f,11f,18f,5f,18f); line(13f,6f,18f,11f); line(4f,22f,20f,22f) }
            "票券" -> { path(3f,6f,21f,6f,21f,10f,18f,12f,21f,14f,21f,18f,3f,18f,3f,14f,6f,12f,3f,10f,3f,6f); line(14f,8f,14f,10f); line(14f,14f,14f,16f) }
            else -> { path(3f,4f,13f,4f,22f,13f,13f,22f,3f,12f,3f,4f); circle(8f,9f,1f) }
        }
        canvas.restore()
    }
}


object McpSnapshot {
    fun json(items: List<Stuff>,tags: List<Tag>,now: Date=Date(),zone: TimeZone=TimeZone.getDefault()): String {
        val timestamp=SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'",Locale.US).apply { timeZone=TimeZone.getTimeZone("UTC") }.format(now)
        return JSONObject().apply {
            put("schema_version",1)
            put("app","有效期限簿")
            put("exported_at",timestamp)
            put("timezone",zone.id)
            put("tags",JSONArray().apply { tags.forEach { tag -> put(JSONObject().apply {
                put("id",tag.id); put("name",tag.name); put("icon",tag.icon)
                put("color",String.format(Locale.US,"#%06X",tag.color and 0xFFFFFF)); put("sort_order",tag.order)
            }) } })
            put("items",JSONArray().apply { items.sortedBy { it.id }.forEach { item -> put(JSONObject().apply {
                put("id",item.id); put("name",item.name); put("expiry_date",item.expiry); put("created_date",item.created)
                put("status",listOf("in_use","used_up","discarded")[item.status]); put("note",item.note)
                put("tag_ids",JSONArray(item.tags.sorted()))
                put("reminder",JSONObject().apply { put("enabled",item.reminder); put("days_before",item.days); put("minute_of_day",item.minute) })
            }) } })
        }.toString(2)
    }
}


object Reminders {
    private val worker = Executors.newSingleThreadExecutor()
    fun refresh(context: Context, done: () -> Unit = {}) {
        worker.execute { try { synchronized(this) { reconcile(context.applicationContext) } } finally { done() } }
    }
    private fun reconcile(context: Context) {
        Store(context).use { store ->
            val manager = context.getSystemService(NotificationManager::class.java)
            if(Build.VERSION.SDK_INT>=26) manager.createNotificationChannel(NotificationChannel("expiry","有效期限提醒",NotificationManager.IMPORTANCE_DEFAULT))
            val alarm = context.getSystemService(AlarmManager::class.java)
            val pending = PendingIntent.getBroadcast(context,0,Intent(context,ReminderReceiver::class.java).setAction("tw.expirybook.REMIND"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarm.cancel(pending)
            if(!store.enabled) { manager.cancelAll(); return }
            val items=store.items()
            items.filter { !it.reminder || it.status != 0 }.forEach { manager.cancel(it.id.toInt()) }
            val eligible=items.filter { it.reminder && it.status==0 && it.delivered!=Rules.token(it) }
            val allowed=(Build.VERSION.SDK_INT<33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED) &&
                    manager.areNotificationsEnabled() &&
                    (Build.VERSION.SDK_INT<26 || manager.getNotificationChannel("expiry").importance!=NotificationManager.IMPORTANCE_NONE)
            if(!allowed) return
            val now=System.currentTimeMillis()
            eligible.filter { Rules.due(it)<=now }.forEach { item ->
                val open=PendingIntent.getActivity(context,item.id.toInt(),Intent(context,MainActivity::class.java).putExtra("item",item.id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val builder=if(Build.VERSION.SDK_INT>=26) Notification.Builder(context,"expiry") else @Suppress("DEPRECATION") Notification.Builder(context)
                manager.notify(item.id.toInt(),builder.setSmallIcon(R.drawable.ic_book).setContentTitle("${item.name}即將過期")
                    .setContentText("${Rules.roc(item.expiry)}・${Rules.expiryText(item.expiry)}").setContentIntent(open).setAutoCancel(true).build())
                store.delivered(item)
            }
            eligible.map { Rules.due(it) }.filter { it>now }.minOrNull()?.let { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,it,pending) }
        }
    }
}
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if(intent.action !in setOf("tw.expirybook.REMIND",Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED,Intent.ACTION_TIME_CHANGED,Intent.ACTION_TIMEZONE_CHANGED)) return
        val pending=goAsync()
        Reminders.refresh(context) { pending.finish() }
    }
}


data class Tag(val id: Long, val name: String, val icon: String, val color: Int, val order: Int)
data class Stuff(val id: Long = 0, val name: String, val expiry: String, val created: String,
                 val status: Int = 0, val note: String = "", val reminder: Boolean = false,
                 val days: Int = 3, val minute: Int = 540, val tags: Set<Long> = setOf(1L), val delivered: String? = null)
data class Filter(val query: String = "", val tags: Set<Long> = emptySet(), val status: Int = 0,
                  val from: String? = null, val to: String? = null) {
    fun toggleTag(id: Long) = copy(tags=if(id in tags) tags-id else tags+id)
    fun searchByTag(id: Long) = copy(tags=setOf(id))
}

object Rules {
    const val soonDays=7
    fun expiryPhase(expiry: String,today: String=today()): Int = remaining(expiry,today).let { when { it<0->2; it<=soonDays->1; else->0 } }
    fun attentionCount(items: List<Stuff>,today: String=today()) = items.count { it.status==0 && expiryPhase(it.expiry,today)!=0 }
    val offsets = listOf(0, 1, 2, 3, 5, 7, 14)
    val offsetNames = listOf("當天", "一天前", "兩天前", "三天前", "五天前", "一周前", "兩周前")
    val statuses = listOf("使用中", "已用完", "已丟棄")
    fun date(year: Int, month: Int, day: Int) = "%04d-%02d-%02d".format(java.util.Locale.US, year, month, day)
    fun today(): String = Calendar.getInstance().let { date(it.get(Calendar.YEAR), it.get(Calendar.MONTH) + 1, it.get(Calendar.DAY_OF_MONTH)) }
    fun calendar(value: String, zone: TimeZone = TimeZone.getDefault()): Calendar {
        val p = value.split('-').map(String::toInt)
        return GregorianCalendar(zone).apply { clear(); isLenient = false; set(p[0], p[1] - 1, p[2]); timeInMillis }
    }
    fun roc(value: String): String = value.split('-').let { "${it[0].toInt() - 1911}/${it[1]}/${it[2]}" }
    fun remaining(expiry: String, today: String = today()): Int =
        ((calendar(expiry, TimeZone.getTimeZone("UTC")).timeInMillis - calendar(today, TimeZone.getTimeZone("UTC")).timeInMillis) / 86400000).toInt()
    fun expiryText(expiry: String): String = remaining(expiry).let { when { it < 0 -> "已過期 ${-it} 天"; it == 0 -> "今天到期"; else -> "還有 $it 天到期" } }
    fun due(item: Stuff): Long = calendar(item.expiry).apply {
        add(Calendar.DAY_OF_MONTH, -item.days); set(Calendar.HOUR_OF_DAY, item.minute / 60); set(Calendar.MINUTE, item.minute % 60)
    }.timeInMillis
    fun token(item: Stuff) = "${item.expiry}/${item.days}/${item.minute}"
    fun attentionExport(items: List<Stuff>, today: String = today()): String = items
        .filter { it.status == 0 && expiryPhase(it.expiry,today) != 0 }
        .sortedWith(compareBy<Stuff> { it.expiry }.thenBy { it.id })
        .joinToString("\n") { item ->
            fun singleLine(value: String) = value.replace(Regex("[\\r\\n]+"), " ")
            "${singleLine(item.name)}-${roc(item.expiry)}-${singleLine(item.note)}"
        }
    fun filter(items: List<Stuff>, f: Filter) = items.filter {
        it.status == f.status && it.tags.containsAll(f.tags) &&
                (it.name.contains(f.query.trim(), true) || it.note.contains(f.query.trim(), true)) &&
                (f.from == null || it.expiry >= f.from) && (f.to == null || it.expiry <= f.to)
    }.sortedWith(compareBy<Stuff> { it.expiry }.thenBy { it.id })
}


class Store(context: Context, name: String = "expiry-book.db") : SQLiteOpenHelper(context.applicationContext, name, null, 1) {
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE Tag(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE, icon TEXT NOT NULL, color INTEGER NOT NULL, sort_order INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE Stuff(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, status INTEGER NOT NULL CHECK(status BETWEEN 0 AND 2), note TEXT NOT NULL, expiryDate TEXT NOT NULL, createDate TEXT NOT NULL, reminder INTEGER NOT NULL, reminder_days INTEGER NOT NULL, reminder_minute INTEGER NOT NULL, delivered TEXT)")
        db.execSQL("CREATE TABLE Stuff_Tag(stuff INTEGER NOT NULL REFERENCES Stuff(id) ON DELETE CASCADE, tag INTEGER NOT NULL REFERENCES Tag(id) ON DELETE CASCADE, PRIMARY KEY(stuff,tag))")
        db.execSQL("CREATE TABLE Setting(setting_key TEXT PRIMARY KEY, setting_value TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL)")
        db.execSQL("INSERT INTO Tag(id,name,icon,color,sort_order) VALUES(1,'其他','標籤',-10053242,0)")
        db.execSQL("INSERT INTO Setting(setting_key,setting_value,updated_at) VALUES('enabled','true',0),('days','3',0),('minute','540',0)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { error("Missing database migration $oldVersion → $newVersion") }
    fun setting(key: String): String = readableDatabase.rawQuery("SELECT setting_value FROM Setting WHERE setting_key=?", arrayOf(key)).use { check(it.moveToFirst()); it.getString(0) }
    val enabled get() = setting("enabled").toBoolean()
    fun settings(enabled: Boolean, days: Int, minute: Int) = transaction { db ->
        mapOf("enabled" to enabled.toString(), "days" to days.toString(), "minute" to minute.toString()).forEach { (k,v) ->
            db.insertWithOnConflict("Setting", null, ContentValues().apply { put("setting_key",k); put("setting_value",v); put("updated_at",System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }
    fun tags(): List<Tag> = readableDatabase.rawQuery("SELECT id,name,icon,color,sort_order FROM Tag ORDER BY sort_order,id", null).use { c ->
        buildList { while(c.moveToNext()) add(Tag(c.getLong(0),c.getString(1),c.getString(2),c.getInt(3),c.getInt(4))) }
    }
    fun items(): List<Stuff> {
        val links = mutableMapOf<Long,MutableSet<Long>>()
        readableDatabase.rawQuery("SELECT stuff,tag FROM Stuff_Tag", null).use { c -> while(c.moveToNext()) links.getOrPut(c.getLong(0)){mutableSetOf()}.add(c.getLong(1)) }
        return readableDatabase.rawQuery("SELECT id,name,expiryDate,createDate,status,note,reminder,reminder_days,reminder_minute,delivered FROM Stuff",null).use { c ->
            buildList { while(c.moveToNext()) add(Stuff(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getInt(4),c.getString(5),c.getInt(6)==1,c.getInt(7),c.getInt(8),links[c.getLong(0)]?.toSet() ?: setOf(1L),c.getString(9))) }
        }
    }
    fun save(item: Stuff): Long {
        require(item.name.isNotBlank()) { "請輸入物品名稱" }
        Rules.calendar(item.expiry)
        require(item.days in Rules.offsets && item.minute in 0..1439)
        var id = item.id
        transaction { db ->
            val old = if(id == 0L) null else items().find { it.id == id }
            val v = ContentValues().apply {
                put("name",item.name.trim()); put("expiryDate",item.expiry); put("createDate",old?.created ?: item.created)
                put("status",item.status); put("note",item.note); put("reminder",if(item.reminder) 1 else 0)
                put("reminder_days",item.days); put("reminder_minute",item.minute)
                put("delivered", if(old != null && Rules.token(old)==Rules.token(item)) old.delivered else null)
            }
            if(id==0L) id=db.insertOrThrow("Stuff",null,v) else check(db.update("Stuff",v,"id=?",arrayOf(id.toString()))==1)
            db.delete("Stuff_Tag","stuff=?",arrayOf(id.toString()))
            item.tags.ifEmpty { setOf(1L) }.forEach { tag -> db.execSQL("INSERT INTO Stuff_Tag(stuff,tag) VALUES(?,?)",arrayOf(id,tag)) }
        }
        return id
    }
    fun status(id: Long, status: Int) { require(status in 0..2); writableDatabase.execSQL("UPDATE Stuff SET status=? WHERE id=?",arrayOf<Any>(status,id)) }
    fun deleteItem(id: Long) { writableDatabase.delete("Stuff","id=?",arrayOf(id.toString())) }
    fun delivered(item: Stuff) { writableDatabase.execSQL("UPDATE Stuff SET delivered=? WHERE id=?",arrayOf<Any>(Rules.token(item),item.id)) }
    fun saveTag(id: Long?, name: String, icon: String, color: Int) {
        require(name.isNotBlank()) { "請輸入標籤名稱" }; require(id != 1L) { "不可編輯預設標籤" }
        require(tags().none { it.id != id && it.name == name.trim() }) { "標籤名稱已存在" }
        val v = ContentValues().apply { put("name",name.trim()); put("icon",icon); put("color",color) }
        if(id==null) { v.put("sort_order", (tags().maxOfOrNull { it.order } ?: -1)+1); writableDatabase.insertOrThrow("Tag",null,v) }
        else writableDatabase.update("Tag",v,"id=?",arrayOf(id.toString()))
    }
    fun deleteTag(id: Long) { require(id!=1L); transaction { db ->
        db.delete("Tag","id=?",arrayOf(id.toString()))
        db.execSQL("INSERT INTO Stuff_Tag(stuff,tag) SELECT id,1 FROM Stuff WHERE NOT EXISTS(SELECT 1 FROM Stuff_Tag WHERE stuff=Stuff.id)")
    } }
    fun reorder(ids: List<Long>) { require(ids.toSet()==tags().map { it.id }.toSet() && ids.distinct().size==ids.size); transaction { db -> ids.forEachIndexed { n,id -> db.execSQL("UPDATE Tag SET sort_order=? WHERE id=?",arrayOf<Any>(n,id)) } } }
    private fun transaction(block: (SQLiteDatabase)->Unit) { val db=writableDatabase; db.beginTransaction(); try { block(db); db.setTransactionSuccessful() } finally { db.endTransaction() } }
}


class TagOrderView @JvmOverloads constructor(context: Context, tags: List<Tag> = emptyList(), private val edit: (Tag)->Unit = {},
                                             private val changed: ()->Unit = {}) : RecyclerView(context) {
    private val order=tags.toMutableList()
    val orderedIds: List<Long> get()=order.map { it.id }
    private val entryOrder=tags.toList()
    private val accent=AtelierPalette.sage
    private val labelColor=AtelierPalette.ink
    private val subdued=AtelierPalette.muted
    private var draggingId: Long?=null
    private fun dp(n: Int)=(n*resources.displayMetrics.density).roundToInt()
    private fun tile(active: Boolean=false)=GradientDrawable().apply { setColor(if(active) AtelierPalette.tint(accent,.3f) else AtelierPalette.paper); cornerRadius=dp(18).toFloat(); if(active) setStroke(dp(1),accent) }
    private val rows=object: Adapter<Holder>() {
        init { setHasStableIds(true) }
        override fun getItemCount()=order.size
        override fun getItemId(position: Int)=order[position].id
        override fun onCreateViewHolder(parent: ViewGroup,viewType: Int)=Holder()
        override fun onBindViewHolder(holder: Holder,position: Int) { holder.bind(order[position],position) }
        override fun onBindViewHolder(holder: Holder,position: Int,payloads: MutableList<Any>) {
            if(payloads.isEmpty()) holder.bind(order[position],position) else holder.bindPosition(position)
        }
    }
    private val touch=ItemTouchHelper(object: ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN,0) {
        override fun isItemViewSwipeEnabled()=false
        override fun getMoveThreshold(viewHolder: ViewHolder)=.18f
        override fun getBoundingBoxMargin()=dp(16)
        override fun onMove(recycler: RecyclerView,source: ViewHolder,target: ViewHolder): Boolean {
            val from=source.bindingAdapterPosition; val to=target.bindingAdapterPosition
            if(from==NO_POSITION || to==NO_POSITION || from==to) return false
            move(from,to); source.itemView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); return true
        }
        override fun onSwiped(viewHolder: ViewHolder,direction: Int) {}
        override fun onSelectedChanged(holder: ViewHolder?,actionState: Int) {
            super.onSelectedChanged(holder,actionState)
            if(actionState==ItemTouchHelper.ACTION_STATE_DRAG && holder!=null) {
                draggingId=holder.itemId; holder.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                holder.itemView.background=tile(true)
                holder.itemView.animate().scaleX(1.025f).scaleY(1.025f).translationZ(dp(12).toFloat()).setDuration(140).start()
            }
        }
        override fun clearView(recycler: RecyclerView,holder: ViewHolder) {
            super.clearView(recycler,holder); draggingId=null
            holder.itemView.background=tile()
            holder.itemView.animate().scaleX(1f).scaleY(1f).translationZ(0f).setDuration(170).start()
        }
        override fun interpolateOutOfBoundsScroll(recycler: RecyclerView,viewSize: Int,out: Int,total: Int,elapsed: Long): Int {
            val ramp=(.25f+elapsed/1200f).coerceAtMost(1f)
            val distance=(abs(out).toFloat()/dp(80)).coerceAtMost(1f)
            return (sign(out.toFloat())*dp(2+(distance*6).roundToInt())*ramp).roundToInt().let { if(it==0) if(out<0) -1 else 1 else it }
        }
    })
    init {
        contentDescription="標籤排序清單"
        layoutManager=LinearLayoutManager(context)
        adapter=rows
        itemAnimator=DefaultItemAnimator().apply { moveDuration=190; addDuration=140; removeDuration=140; supportsChangeAnimations=false }
        setPadding(dp(4),dp(8),dp(4),dp(8)); clipToPadding=false; isVerticalScrollBarEnabled=false
        addItemDecoration(object: ItemDecoration() {
            private val pen=android.graphics.Paint().apply { color=AtelierPalette.line; strokeWidth=dp(1).toFloat() }
            override fun onDraw(canvas: android.graphics.Canvas,parent: RecyclerView,state: State) {
                for(i in 0 until parent.childCount) { val child=parent.getChildAt(i); val y=child.bottom+child.translationY+dp(4); canvas.drawLine(dp(12).toFloat(),y,width-dp(12).toFloat(),y,pen) }
            }
        })
        touch.attachToRecyclerView(this)
    }
    fun resetOrder() { if(orderedIds==entryOrder.map { it.id }) return; order.clear(); order.addAll(entryOrder); rows.notifyDataSetChanged(); changed(); announceForAccessibility("已復原排序") }
    private fun move(from: Int,to: Int) {
        if(from !in order.indices || to !in order.indices || from==to) return
        val item=order.removeAt(from); order.add(to,item); rows.notifyItemMoved(from,to)
        rows.notifyItemRangeChanged(min(from,to),abs(from-to)+1,"position"); changed()
    }
    private fun moveTo(holder: Holder,destination: Int) {
        val from=holder.bindingAdapterPosition
        if(from==NO_POSITION) return
        val to=destination.coerceIn(0,order.lastIndex); if(from==to) return
        val name=order[from].name; move(from,to); smoothScrollToPosition(to)
        announceForAccessibility("$name，移至第 ${to+1} 位")
    }
    private fun options(holder: Holder,anchor: View) {
        val p=holder.bindingAdapterPosition; if(p==NO_POSITION) return
        PopupMenu(context,anchor).apply {
            menu.add(0,1,0,"上移").isEnabled=p>0
            menu.add(0,2,1,"下移").isEnabled=p<order.lastIndex
            menu.add(0,3,2,"移到最上").isEnabled=p>0
            menu.add(0,4,3,"移到最下").isEnabled=p<order.lastIndex
            setOnMenuItemClickListener { item ->
                val current=holder.bindingAdapterPosition
                if(current!=NO_POSITION) moveTo(holder,when(item.itemId) { 1->current-1; 2->current+1; 3->0; else->order.lastIndex }); true
            }; show()
        }
    }
    private fun icon(name: String,label: String,color: Int=labelColor)=ImageButton(context).apply {
        setImageDrawable(LineIcon(name,color,dp(21))); contentDescription=label
        background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x188FA394),null,null)
        setPadding(dp(13),dp(13),dp(13),dp(13)); layoutParams=LinearLayout.LayoutParams(dp(48),dp(48))
        if(android.os.Build.VERSION.SDK_INT>=26) tooltipText=label
    }
    inner class Holder : ViewHolder(LinearLayout(context).apply {
        orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL; setPadding(dp(10),dp(12),dp(4),dp(12)); background=tile()
        layoutParams=LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT).apply { bottomMargin=dp(10) }
    }) {
        val ordinal=TextView(context).apply { textSize=11f; typeface=android.graphics.Typeface.MONOSPACE; setTextColor(subdued); gravity=Gravity.CENTER; importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        private val symbol=ImageView(context)
        private val title=TextView(context).apply { textSize=16f; setTextColor(labelColor); setPadding(dp(10),0,dp(4),0) }
        private val editButton=icon("edit","編輯")
        private val handle=icon("drag","拖曳排序",subdued)
        init {
            val r=itemView as LinearLayout
            r.addView(ordinal,LinearLayout.LayoutParams(dp(23),-2)); r.addView(symbol,LinearLayout.LayoutParams(dp(32),dp(40)))
            r.addView(title,LinearLayout.LayoutParams(0,-2,1f)); r.addView(editButton); r.addView(handle)
            editButton.setOnClickListener { val p=bindingAdapterPosition; if(p!=NO_POSITION) edit(order[p]) }
            handle.setOnClickListener { options(this,handle) }
            handle.setOnLongClickListener { if(bindingAdapterPosition!=NO_POSITION) touch.startDrag(this); true }
            itemView.accessibilityDelegate=object: View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View,info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host,info)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.move_tag_up,"上移"))
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.move_tag_down,"下移"))
                }
                override fun performAccessibilityAction(host: View,action: Int,args: android.os.Bundle?): Boolean {
                    val p=bindingAdapterPosition
                    if(p!=NO_POSITION && action==R.id.move_tag_up) { moveTo(this@Holder,p-1); return true }
                    if(p!=NO_POSITION && action==R.id.move_tag_down) { moveTo(this@Holder,p+1); return true }
                    return super.performAccessibilityAction(host,action,args)
                }
            }
        }
        fun bind(tag: Tag,position: Int) {
            ordinal.text=String.format(java.util.Locale.TAIWAN,"%02d",position+1); title.text=tag.name
            symbol.setImageDrawable(LineIcon(tag.icon,labelColor,dp(22))); symbol.background=GradientDrawable().apply { setColor(AtelierPalette.tint(tag.color,.45f)); cornerRadius=dp(20).toFloat() }; symbol.setPadding(dp(5),dp(7),dp(5),dp(7))
            editButton.visibility=if(tag.id==1L) View.INVISIBLE else View.VISIBLE
            editButton.isEnabled=tag.id!=1L; editButton.isClickable=tag.id!=1L
            handle.contentDescription="排序選項 ${tag.name}"; if(android.os.Build.VERSION.SDK_INT>=26) handle.tooltipText="點選移動／長按拖曳"
            itemView.contentDescription="${tag.name}，第 ${position+1} 位"; itemView.background=tile(tag.id==draggingId)
        }
        fun bindPosition(position: Int) {
            ordinal.text=String.format(java.util.Locale.TAIWAN,"%02d",position+1)
            itemView.contentDescription="${order[position].name}，第 ${position+1} 位"
        }
    }
}

object TagStyles {
    val icons=listOf("標籤","糖果","飲料","餅乾","冰箱","水果","藥品","保養","日用品",
        "蔬菜","肉類","魚類","雞蛋","麵包","乳製品","咖啡","茶葉","罐頭","調味料","冷凍","清潔","衣物","寵物","文具","票券")
    val colors=listOf("白色" to "#FFFFFF", "石墨" to "#404040", "灰色" to "#A6A6A6", "深藍" to "#203864", "藍色" to "#4472C4",
        "紅色" to "#C00000", "橘色" to "#ED7D31", "黃色" to "#FFC000", "綠色" to "#548235", "紫色" to "#7030A0",
        "粉紅色" to "#FF66A3", "珊瑚" to "#FF6F61", "磚紅" to "#A63D40", "蜜桃" to "#F4B183", "杏色" to "#FFE699",
        "萊姆" to "#92D050", "橄欖" to "#808000", "松綠" to "#008050", "薄荷" to "#66CC99", "青色" to "#008C95",
        "湖水" to "#00B0F0", "靛藍" to "#3F51B5", "薰衣草" to "#B4A7D6", "玫瑰" to "#C0508B", "棕色" to "#996633")
    fun lightText(color: Int): Boolean {
        fun linear(channel: Int): Double { val v=channel/255.0; return if(v<=.04045) v/12.92 else Math.pow((v+.055)/1.055,2.4) }
        val luminance=.2126*linear((color shr 16) and 255)+.7152*linear((color shr 8) and 255)+.0722*linear(color and 255)
        return luminance<.179
    }
}

