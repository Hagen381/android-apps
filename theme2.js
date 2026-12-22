const fs=require('fs');
function ed(p,f){let s=fs.readFileSync(p,'utf8');const rep=(a,b)=>{const n=s.split(a).length-1;if(n!==1)throw new Error(p+' count '+n+': '+a.slice(0,70));s=s.replace(a,()=>b);};f(rep);fs.writeFileSync(p,s);}
ed('Sport.kt',rep=>{
rep(`/** Stil „Sport Digital“`,`/** Farbschema: Rot (Standard) oder Blau. Wird beim App-Start geladen, Umschalten baut die Seiten neu auf. */
object Theme {
    @Volatile var blue = false
    fun load(ctx: Context) { blue = ctx.getSharedPreferences("start", Context.MODE_PRIVATE).getBoolean("theme_blue", false) }
    fun set(ctx: Context, b: Boolean) { blue = b; ctx.getSharedPreferences("start", Context.MODE_PRIVATE).edit().putBoolean("theme_blue", b).apply() }
}

/** Themenfarbe: Rottöne werden im blauen Schema zu Blautönen (gleiche Helligkeit und Sättigung). */
fun tc(c: Int): Int {
    if (!Theme.blue) return c
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(c, hsv)
    hsv[0] = (hsv[0] + 222f) % 360f
    return android.graphics.Color.HSVToColor(c ushr 24, hsv)
}

/** Stil „Sport Digital“`);
});
ed('Ui.kt',rep=>{
rep(`    companion object { private var bmp: android.graphics.Bitmap? = null }`,`    companion object { private var bmp: android.graphics.Bitmap? = null; private var bmpBlue = false }`);
rep(`        if (bmp == null) bmp = try {
            android.graphics.BitmapFactory.decodeResource(ctx.resources, R.drawable.grill,`,`        if (bmp == null || bmpBlue != Theme.blue) bmp = try {
            bmpBlue = Theme.blue
            android.graphics.BitmapFactory.decodeResource(ctx.resources, if (Theme.blue) R.drawable.grill_blau else R.drawable.grill,`);
rep(`            val left = if (sport) w * emblemX - dw * 0.49f else (w * emblemX - dw * 0.49f).coerceIn(w - dw, 0f)`,
`            val em = if (bmpBlue) 0.46f else 0.49f   // Lage des Toyota-Zeichens im Foto
            val left = if (sport) w * emblemX - dw * em else (w * emblemX - dw * em).coerceIn(w - dw, 0f)`);
});
ed('Vigo.kt',rep=>{
rep(`class VigoApp : Application() {
    override fun onCreate() {
        super.onCreate()
`,`class VigoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Theme.load(this)
`);
});
ed('MainActivity.kt',rep=>{
rep(`        pill(pNight)
`,`        pill(pNight)
        // Farbschema Rot / Blau
        pill(Pill(this, R.drawable.ic_light, if (Theme.blue) "Blau" else "Rot") {
            Theme.set(this, !Theme.blue)
            recreate()
        })
`);
});
