package de.freehedgefund.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.*

private val Bg = Color(0xFF080D17)
private val Panel = Color(0xFF111A29)
private val Panel2 = Color(0xFF172337)
private val Green = Color(0xFF38D9A9)
private val Red = Color(0xFFFF7185)
private val Muted = Color(0xFF8493A8)
private val White = Color(0xFFEAF0F8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createChannel(this)
        PriceAlertScheduler.schedule(this)
        setContent { HedgeApp(this) }
    }
}

data class Quote(val symbol: String, val name: String, val price: Double, val change: Double, val history: List<Double>, val updated: String)
data class PriceAlert(val id: Long, val symbol: String, val target: Double, val direction: String, val active: Boolean = true)

object Store {
    private const val PREF = "hf_local"
    fun symbols(c: Context): List<String> = c.getSharedPreferences(PREF, 0).getString("symbols", "AAPL.US,MSFT.US,NVDA.US,SPY.US,BTCUSD")!!.split(",").filter { it.isNotBlank() }
    fun saveSymbols(c: Context, xs: List<String>) { c.getSharedPreferences(PREF, 0).edit().putString("symbols", xs.distinct().joinToString(",")).apply() }
    fun alerts(c: Context): List<PriceAlert> {
        val raw = c.getSharedPreferences(PREF, 0).getString("alerts", "[]") ?: "[]"
        return try { val a=JSONArray(raw); (0 until a.length()).map { val o=a.getJSONObject(it); PriceAlert(o.getLong("id"),o.getString("symbol"),o.getDouble("target"),o.getString("direction"),o.optBoolean("active",true)) } } catch (_:Exception) { emptyList() }
    }
    fun saveAlerts(c: Context, xs: List<PriceAlert>) { val a=JSONArray(); xs.forEach { a.put(JSONObject().put("id",it.id).put("symbol",it.symbol).put("target",it.target).put("direction",it.direction).put("active",it.active)) }; c.getSharedPreferences(PREF,0).edit().putString("alerts",a.toString()).apply() }
}

object MarketData {
    suspend fun quote(symbol: String): Quote? = withContext(Dispatchers.IO) {
        try {
            val s = symbol.trim().lowercase(Locale.US)
            val url = "https://stooq.com/q/d/l/?s=$s&i=d"
            val csv = URL(url).openConnection().apply { connectTimeout=9000; readTimeout=9000; setRequestProperty("User-Agent","Mozilla/5.0") }.getInputStream().bufferedReader().use { it.readText() }
            val rows = csv.lines().drop(1).mapNotNull { line ->
                val p=line.split(","); if(p.size<6) null else p[4].toDoubleOrNull()?.let { p[0] to it }
            }
            if(rows.size < 2) return@withContext null
            val closes=rows.map{it.second}; val last=closes.last(); val prev=closes[closes.lastIndex-1]
            Quote(symbol.uppercase(), prettyName(symbol), last, (last/prev-1)*100, closes.takeLast(90), rows.last().first)
        } catch (_:Exception) { null }
    }
    private fun prettyName(s:String)=when(s.uppercase()) { "AAPL.US"->"Apple"; "MSFT.US"->"Microsoft"; "NVDA.US"->"NVIDIA"; "SPY.US"->"S&P 500 ETF"; "QQQ.US"->"Nasdaq 100 ETF"; "GLD.US"->"Gold ETF"; "SLV.US"->"Silver ETF"; "TSLA.US"->"Tesla"; "AMZN.US"->"Amazon"; "GOOGL.US"->"Alphabet"; else->s.uppercase() }
}

class PriceAlertWorker(ctx: Context, params: WorkerParameters): CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val alerts=Store.alerts(applicationContext).filter{it.active}
        var changed=false
        alerts.groupBy{it.symbol}.forEach { (symbol, group) ->
            val q=MarketData.quote(symbol) ?: return@forEach
            group.forEach { a ->
                val hit=if(a.direction=="ABOVE") q.price>=a.target else q.price<=a.target
                if(hit) {
                    notifyPrice(applicationContext,a,q.price)
                    val all=Store.alerts(applicationContext).map{if(it.id==a.id) it.copy(active=false) else it}
                    Store.saveAlerts(applicationContext,all); changed=true
                }
            }
        }
        return Result.success()
    }
}
object PriceAlertScheduler { fun schedule(c:Context) { val req=PeriodicWorkRequestBuilder<PriceAlertWorker>(15,TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(); WorkManager.getInstance(c).enqueueUniquePeriodicWork("hf_price_alerts",ExistingPeriodicWorkPolicy.KEEP,req) } }

private fun createChannel(c:Context) { if(Build.VERSION.SDK_INT>=26) { val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager; nm.createNotificationChannel(NotificationChannel("price_alerts","Preisalarme",NotificationManager.IMPORTANCE_HIGH)) } }
private fun notifyPrice(c:Context,a:PriceAlert,price:Double) { val n=NotificationCompat.Builder(c,"price_alerts").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Preisziel erreicht: ${a.symbol}").setContentText("Kurs: ${fmt(price)} – Ziel: ${fmt(a.target)}").setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build(); (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(a.id.toInt(),n) }

@Composable fun HedgeApp(context:Context) {
    var tab by remember { mutableStateOf(0) }
    var quotes by remember { mutableStateOf<List<Quote>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var alerts by remember { mutableStateOf(Store.alerts(context)) }
    var symbols by remember { mutableStateOf(Store.symbols(context)) }
    var selected by remember { mutableStateOf<Quote?>(null) }
    var addSymbol by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }
    var showAlert by remember { mutableStateOf(false) }
    var alertSymbol by remember { mutableStateOf("AAPL.US") }
    var alertTarget by remember { mutableStateOf("") }
    var alertDirection by remember { mutableStateOf("ABOVE") }
    val scope= rememberCoroutineScope()
    val permission= rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { if(Build.VERSION.SDK_INT>=33 && ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    fun refresh() { scope.launch { loading=true; quotes=symbols.mapNotNull { MarketData.quote(it) }; loading=false } }
    LaunchedEffect(symbols) { refresh() }
    MaterialTheme(colorScheme=darkColorScheme(primary=Green,background=Bg,surface=Panel,onBackground=White,onSurface=White)) {
        Surface(Modifier.fillMaxSize(),color=Bg) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal=20.dp, vertical=18.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).background(Green.copy(alpha=.14f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){ Icon(Icons.Default.ShowChart,null,tint=Green) }
                    Spacer(Modifier.width(11.dp)); Column(Modifier.weight(1f)){ Text("HEDGEFUND",fontSize=16.sp,fontWeight=FontWeight.Black,letterSpacing=1.5.sp); Text("MANAGER  /  FREE",fontSize=10.sp,color=Muted,letterSpacing=2.sp) }
                    IconButton(onClick={refresh()}) { Icon(Icons.Default.Refresh,null,tint=if(loading)Green else Muted) }
                }
                if(selected!=null) AssetDetail(selected!!,onBack={selected=null},onAlert={alertSymbol=selected!!.symbol;showAlert=true})
                else when(tab) {
                    0 -> Dashboard(quotes,loading,alerts.size,onSelect={selected=it},onAdd={showAdd=true},onRefresh={refresh()})
                    1 -> Markets(quotes,onSelect={selected=it},onAdd={showAdd=true})
                    2 -> AlertsScreen(alerts,onAdd={showAlert=true},onDelete={id->alerts=alerts.filterNot{it.id==id};Store.saveAlerts(context,alerts)})
                    else -> LearnScreen()
                }
                if(selected==null) Navigation(tab){tab=it}
            }
        }
    }
    if(showAdd) AlertDialog(onDismissRequest={showAdd=false},title={Text("Asset hinzufügen")},text={ OutlinedTextField(addSymbol,{addSymbol=it.uppercase()},label={Text("Ticker (z. B. AAPL.US, BTCUSD)")},singleLine=true) },confirmButton={TextButton(onClick={ val s=addSymbol.trim(); if(s.isNotEmpty()){symbols=(symbols+s).distinct();Store.saveSymbols(context,symbols);addSymbol="";showAdd=false} }){Text("Hinzufügen")} },dismissButton={TextButton(onClick={showAdd=false}){Text("Abbrechen")}})
    if(showAlert) AlertDialog(onDismissRequest={showAlert=false},title={Text("Neuer Preisalarm")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){OutlinedTextField(alertSymbol,{alertSymbol=it.uppercase()},label={Text("Ticker")},singleLine=true);OutlinedTextField(alertTarget,{alertTarget=it},label={Text("Zielkurs")},singleLine=true);Row(verticalAlignment=Alignment.CenterVertically){FilterChip(selected=alertDirection=="ABOVE",onClick={alertDirection="ABOVE"},label={Text("Über")});Spacer(Modifier.width(8.dp));FilterChip(selected=alertDirection=="BELOW",onClick={alertDirection="BELOW"},label={Text("Unter")})};Text("Prüfung etwa alle 15 Minuten, sofern Android Hintergrundarbeit zulässt.",fontSize=11.sp,color=Muted)}},confirmButton={TextButton(onClick={val v=alertTarget.replace(',','.').toDoubleOrNull();if(v!=null&&v>0){alerts=alerts+PriceAlert(System.currentTimeMillis(),alertSymbol.trim(),v,alertDirection);Store.saveAlerts(context,alerts);showAlert=false;alertTarget=""}}){Text("Alarm speichern")}},dismissButton={TextButton(onClick={showAlert=false}){Text("Abbrechen")}})
}

@Composable private fun ColumnScope.Dashboard(quotes:List<Quote>,loading:Boolean,alertCount:Int,onSelect:(Quote)->Unit,onAdd:()->Unit,onRefresh:()->Unit) {
    LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=18.dp, vertical=4.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        item { Column { Text("MARKTÜBERSICHT",fontSize=11.sp,color=Muted,letterSpacing=2.sp); Spacer(Modifier.height(6.dp)); Text("Guten Tag.",fontSize=28.sp,fontWeight=FontWeight.Bold); Text("Dein Long-only Investment Cockpit.",color=Muted,fontSize=13.sp) } }
        item { Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) { MetricCard("WATCHLIST",quotes.size.toString(),"Assets",Modifier.weight(1f)); MetricCard("ALARME",alertCount.toString(),"Aktiv / gesamt",Modifier.weight(1f)); MetricCard("DATEN",if(loading)"…" else "DAILY","Stooq Feed",Modifier.weight(1f)) } }
        item { Row(verticalAlignment=Alignment.CenterVertically){Text("DEINE WATCHLIST",fontWeight=FontWeight.Bold,fontSize=13.sp,letterSpacing=1.sp,modifier=Modifier.weight(1f)); TextButton(onClick=onAdd){Icon(Icons.Default.Add,null);Text("Asset")} } }
        if(loading && quotes.isEmpty()) item { Box(Modifier.fillMaxWidth().padding(30.dp),contentAlignment=Alignment.Center){CircularProgressIndicator(color=Green)} }
        if(!loading && quotes.isEmpty()) item { CardBlock { Text("Noch keine Kursdaten verfügbar",fontWeight=FontWeight.Bold); Text("Ticker prüfen oder später erneut laden. Stooq deckt nicht alle Märkte und Symbole ab.",color=Muted,fontSize=12.sp); TextButton(onClick=onRefresh){Text("Erneut versuchen")} } }
        items(quotes){ q->QuoteRow(q){onSelect(q)} }
        item { Text("Datenquelle: Stooq · Tageskurse · ${quotes.firstOrNull()?.updated ?: "—"}",fontSize=10.sp,color=Muted,modifier=Modifier.padding(bottom=8.dp)) }
    }
}
@Composable private fun ColumnScope.Markets(quotes:List<Quote>,onSelect:(Quote)->Unit,onAdd:()->Unit){Column(Modifier.weight(1f).padding(horizontal=18.dp)){Row(verticalAlignment=Alignment.CenterVertically){Text("MÄRKTE",fontWeight=FontWeight.Bold,fontSize=22.sp,modifier=Modifier.weight(1f));TextButton(onClick=onAdd){Text("+ Ticker")}};Text("Aktien, ETFs, Rohstoffe und weitere Symbole über den Datenfeed.",color=Muted,fontSize=12.sp);Spacer(Modifier.height(14.dp));LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)){items(quotes){QuoteRow(it){onSelect(it)}}}}}
@Composable private fun ColumnScope.AlertsScreen(alerts:List<PriceAlert>,onAdd:()->Unit,onDelete:(Long)->Unit){Column(Modifier.weight(1f).padding(horizontal=18.dp)){Row(verticalAlignment=Alignment.CenterVertically){Text("PREISALARME",fontWeight=FontWeight.Bold,fontSize=21.sp,modifier=Modifier.weight(1f));TextButton(onClick=onAdd){Icon(Icons.Default.Add,null);Text("Neu")}};Text("Einmalige Kursalarme · lokale Benachrichtigungen",color=Muted,fontSize=12.sp);Spacer(Modifier.height(14.dp));if(alerts.isEmpty()) CardBlock { Icon(Icons.Default.NotificationsNone,null,tint=Green);Text("Noch keine Alarme",fontWeight=FontWeight.Bold);Text("Lege ein Kursziel fest und lass die App es regelmäßig prüfen.",color=Muted,fontSize=12.sp);TextButton(onClick=onAdd){Text("Ersten Alarm erstellen")} };LazyColumn(verticalArrangement=Arrangement.spacedBy(9.dp)){items(alerts){a->CardBlock{Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(a.symbol,fontWeight=FontWeight.Bold);Text("${if(a.direction=="ABOVE")"Über" else "Unter"} ${fmt(a.target)}",color=Muted,fontSize=12.sp)};Text(if(a.active)"AKTIV" else "AUSGELÖST",color=if(a.active)Green else Muted,fontSize=10.sp);IconButton(onClick={onDelete(a.id)}){Icon(Icons.Default.DeleteOutline,null,tint=Muted)}}}}}}}
@Composable private fun ColumnScope.AssetDetail(q:Quote,onBack:()->Unit,onAlert:()->Unit){Column(Modifier.weight(1f).padding(horizontal=18.dp)){TextButton(onClick=onBack){Icon(Icons.Default.ArrowBack,null);Text("Zurück")};Text(q.name.uppercase(),fontSize=11.sp,color=Muted,letterSpacing=2.sp);Text(q.symbol,fontSize=25.sp,fontWeight=FontWeight.Bold);Row(verticalAlignment=Alignment.Bottom){Text(fmt(q.price),fontSize=31.sp,fontWeight=FontWeight.Bold);Spacer(Modifier.width(10.dp));Text("${if(q.change>=0)"+" else ""}${"%.2f".format(Locale.US,q.change)}%",color=if(q.change>=0)Green else Red,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(bottom=6.dp))};Spacer(Modifier.height(14.dp));CardBlock{Text("KURSVERLAUF · LETZTE ${q.history.size} HANDELSTAGE",fontSize=10.sp,color=Muted,letterSpacing=1.sp);Spacer(Modifier.height(10.dp));PriceChart(q.history,Modifier.fillMaxWidth().height(170.dp))};Spacer(Modifier.height(12.dp));val rsi=rsi(q.history);val sma20=q.history.takeLast(20).average();val sma50=q.history.takeLast(50).average();val score=((if(q.price>sma20)25 else 0)+(if(q.price>sma50)25 else 0)+(if(rsi in 45.0..70.0)25 else 0)+(if(q.change>0)25 else 0));CardBlock{Text("TECHNISCHE KENNZAHLEN",fontWeight=FontWeight.Bold,fontSize=12.sp);Spacer(Modifier.height(10.dp));MetricLine("RSI (14)","%.1f".format(Locale.US,rsi));MetricLine("SMA 20",fmt(sma20));MetricLine("SMA 50",fmt(sma50));MetricLine("Long-Momentum Score","$score / 100",Green);Text("Vereinfachter Indikator-Score, kein verlässliches Kaufsignal.",fontSize=10.sp,color=Muted)};Spacer(Modifier.height(12.dp));Button(onClick=onAlert,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Green,contentColor=Bg)){Icon(Icons.Default.NotificationsActive,null);Spacer(Modifier.width(8.dp));Text("PREISALARM EINRICHTEN",fontWeight=FontWeight.Bold)};Text("Letzter Datenstand: ${q.updated} · Tagesdaten",fontSize=10.sp,color=Muted,modifier=Modifier.padding(top=10.dp))}}
@Composable private fun ColumnScope.LearnScreen(){LazyColumn(Modifier.weight(1f).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){item{Text("WISSEN & METHODIK",fontWeight=FontWeight.Bold,fontSize=21.sp);Text("Kurz erklärt – jede Kennzahl soll nachvollziehbar bleiben.",color=Muted,fontSize=12.sp)};items(listOf("RSI (Relative Strength Index)" to "Momentum-Oszillator von 0 bis 100. Werte über 70 gelten oft als überkauft, unter 30 als überverkauft. Das ist kein automatisches Handelssignal.","SMA 20 / 50" to "Einfacher gleitender Durchschnitt der letzten 20 bzw. 50 Handelstage. Er glättet Kursschwankungen und zeigt Trends.","Long-Momentum Score" to "Eine einfache Orientierung aus Kurslage gegenüber gleitenden Durchschnitten, RSI und Tagesveränderung. Kein KI-Modell und keine Anlageempfehlung.","Preisalarme" to "Die App prüft gespeicherte Kursziele im Hintergrund ungefähr alle 15 Minuten. Android kann Prüfungen verzögern; keine Echtzeitgarantie.","Datenqualität" to "Kostenlose Datenfeeds können verzögert, unvollständig oder zeitweise nicht erreichbar sein. Immer Symbol und Zeitstempel prüfen.")){(title,body)->CardBlock{Text(title,fontWeight=FontWeight.Bold);Text(body,color=Muted,fontSize=12.sp,lineHeight=18.sp)}}};item{Text("Keine Anlageberatung. Vergangene Wertentwicklung ist kein verlässlicher Indikator für zukünftige Ergebnisse.",color=Muted,fontSize=10.sp,modifier=Modifier.padding(vertical=8.dp))}}}

@Composable private fun Navigation(tab:Int,onTab:(Int)->Unit){NavigationBar(containerColor=Panel){val items=listOf("Übersicht" to Icons.Default.Dashboard,"Märkte" to Icons.Default.TrendingUp,"Alarme" to Icons.Default.Notifications,"Wissen" to Icons.Default.School);items.forEachIndexed{index,p->NavigationBarItem(selected=tab==index,onClick={onTab(index)},icon={Icon(p.second,null)},label={Text(p.first,fontSize=10.sp)},colors=NavigationBarItemDefaults.colors(selectedIconColor=Green,selectedTextColor=Green,indicatorColor=Green.copy(alpha=.12f),unselectedIconColor=Muted,unselectedTextColor=Muted))}}}
@Composable private fun MetricCard(label:String,value:String,sub:String,modifier:Modifier=Modifier){Card(modifier,colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(16.dp)){Column(Modifier.padding(12.dp)){Text(label,fontSize=9.sp,color=Muted,letterSpacing=1.sp);Spacer(Modifier.height(6.dp));Text(value,fontSize=20.sp,fontWeight=FontWeight.Bold);Text(sub,fontSize=9.sp,color=Muted)}}}
@Composable private fun CardBlock(content:@Composable ColumnScope.()->Unit){Card(colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(15.dp),content=content)}}
@Composable private fun QuoteRow(q:Quote,onClick:()->Unit){Card(Modifier.fillMaxWidth().clickable(onClick=onClick),colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(14.dp)){Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(q.name,fontWeight=FontWeight.SemiBold);Text(q.symbol,fontSize=10.sp,color=Muted)};Column(horizontalAlignment=Alignment.End){Text(fmt(q.price),fontWeight=FontWeight.Bold);Text("${if(q.change>=0)"+" else ""}${"%.2f".format(Locale.US,q.change)}%",fontSize=11.sp,color=if(q.change>=0)Green else Red)}}}}
@Composable private fun MetricLine(label:String,value:String,color:Color=White){Row(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.SpaceBetween){Text(label,color=Muted,fontSize=12.sp);Text(value,color=color,fontSize=12.sp,fontWeight=FontWeight.SemiBold)}}
@Composable private fun PriceChart(values:List<Double>,modifier:Modifier=Modifier){Canvas(modifier){if(values.size<2)return@Canvas;val lo=values.minOrNull()?:0.0;val hi=values.maxOrNull()?:1.0;val range=(hi-lo).takeIf{it>0}?:1.0;val pts=values.mapIndexed{i,v->Offset(size.width*i/(values.size-1),size.height-(v-lo).toFloat()/range.toFloat()*size.height)};for(i in 0 until 3){val y=size.height*i/2;drawLine(Panel2,Offset(0f,y),Offset(size.width,y),1f)};val path=Path().apply{moveTo(pts.first().x,pts.first().y);pts.drop(1).forEach{lineTo(it.x,it.y)}};drawPath(path,Green,style=androidx.compose.ui.graphics.drawscope.Stroke(width=3f));val fill=Path().apply{addPath(path);lineTo(size.width,size.height);lineTo(0f,size.height);close()};drawPath(fill,Brush.verticalGradient(listOf(Green.copy(alpha=.22f),Color.Transparent)))}}
private fun rsi(xs:List<Double>):Double{if(xs.size<15)return 50.0;val ds=xs.zipWithNext{a,b->b-a}.takeLast(14);val up=ds.filter{it>0}.sum()/14;val down=-ds.filter{it<0}.sum()/14;return if(down==0.0)100.0 else 100-100/(1+up/down)}
private fun fmt(v:Double)=NumberFormat.getCurrencyInstance(Locale.US).format(v)
