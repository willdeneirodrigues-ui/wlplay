package br.com.wl.meuplayer

import android.app.*
import android.os.*
import android.content.*
import android.net.Uri
import android.provider.DocumentsContract
import android.media.MediaPlayer
import android.media.MediaExtractor
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.AudioManager
import android.graphics.BitmapFactory
import android.view.MotionEvent
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.graphics.Color
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.content.pm.PackageManager
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import java.util.Locale
import kotlin.random.Random

class MainActivity : ComponentActivity() {
    data class Track(val title:String, val uri:Uri)
    data class Album(val name:String, val uri:Uri, val cover:Uri?, val tracks:MutableList<Track>)
    private val albums = mutableListOf<Album>()
    private var albumIndex = -1
    private var trackIndex = -1
    private var mode = 0 // CD, aleatório, repetir faixa, repetir CD
    private var repeatCd = false
    private var autoNextCd = true
    private var player: MediaPlayer? = null
    private var equalizer: Equalizer? = null
    private var loudness: LoudnessEnhancer? = null
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var times: TextView
    private lateinit var seek: SeekBar
    private lateinit var play: Button
    private lateinit var status: TextView
    private lateinit var artwork: ImageView
    private var monoEnabled = false
    private var miniView: View? = null
    private var miniWindowManager: WindowManager? = null
    private val ringtonePicker = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        val track = currentTrackUri()
        if (uri != null && track != null) {
            val start = ringtoneStartMs
            val end = ringtoneEndMs
            Thread {
                try {
                    WavExporter.export(contentResolver, track, uri, start, end)
                    runOnUiThread { toast("Toque WAV salvo com sucesso.") }
                } catch (e: Exception) {
                    runOnUiThread { toast("Falha ao exportar WAV: ${e.localizedMessage}") }
                }
            }.start()
        }
    }
    private var ringtoneStartMs = 0L
    private var ringtoneEndMs = 30000L
    private val handler = Handler(Looper.getMainLooper())
    private var dragging = false
    private var accent = Color.rgb(16,185,129)
    private val themes = listOf("Verde" to Color.rgb(16,185,129), "Azul" to Color.rgb(56,189,248),
        "Azul Royal" to Color.rgb(99,102,241), "Roxo" to Color.rgb(168,85,247),
        "Vermelho" to Color.rgb(239,68,68), "Laranja" to Color.rgb(249,115,22),
        "Dourado" to Color.rgb(251,191,36), "Prata" to Color.LTGRAY)

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            scanFolder(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        player = PlaybackHolder.player
        if (player != null) play.text = if (player?.isPlaying == true) "Ⅱ" else "▶"
        handler.post(updateClock)
    }

    private fun buildScreen() {
        val frame = FrameLayout(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(22,28,22,24)
            setBackgroundColor(Color.rgb(5,6,8))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val brand = TextView(this).apply { text="MEU PLAYER PESSOAL"; textSize=15f; setTextColor(Color.WHITE); typeface=android.graphics.Typeface.DEFAULT_BOLD }
        top.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button("CDs / Faixas") { showAlbums() })
        top.addView(button("⚙") { showSettings() })
        root.addView(top)
        val spacer = View(this); root.addView(spacer, LinearLayout.LayoutParams(1,0,1f))
        title = TextView(this).apply { text="Escolha sua pasta de CDs"; textSize=26f; setTextColor(Color.WHITE); typeface=android.graphics.Typeface.DEFAULT_BOLD }
        subtitle = TextView(this).apply { text="Abra as configurações para adicionar sua pasta de MP3"; textSize=13f; setTextColor(0xffb8bec8) }
        root.addView(title); root.addView(subtitle)
        artwork = ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xff101820); contentDescription="Capa do CD" }
        root.addView(artwork, LinearLayout.LayoutParams(-1,0,1.0f).apply { topMargin=12; bottomMargin=10 })
        seek = SeekBar(this).apply { max=1000; progressTintList=android.content.res.ColorStateList.valueOf(accent); thumbTintList=android.content.res.ColorStateList.valueOf(accent)
            setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s:SeekBar?,p:Int,u:Boolean) { if(u) times.text="${fmt((player?.currentPosition?:0)/1000)} / ${fmt((player?.duration?:0)/1000)}" }
                override fun onStartTrackingTouch(s:SeekBar?) { dragging=true }
                override fun onStopTrackingTouch(s:SeekBar?) { dragging=false; player?.seekTo((player?.duration?:0)*s!!.progress/1000) }
            })
        }
        root.addView(seek)
        times = TextView(this).apply { text="0:00 / 0:00"; setTextColor(0xffb8bec8); textSize=12f }
        root.addView(times)
        val controls = LinearLayout(this).apply { gravity=Gravity.CENTER; setPadding(0,18,0,8) }
        controls.addView(button("⏮") { previous() })
        play = button("▶") { togglePlayback() }.apply { textSize=24f; setTextColor(Color.BLACK); setBackgroundColor(accent) }
        controls.addView(play, LinearLayout.LayoutParams(0,68,1f))
        controls.addView(button("⏭") { next(false) })
        controls.addView(button("↻") { mode=(mode+1)%4; toast(listOf("CD inteiro","Aleatório","Repetir faixa","Repetir CD")[mode]) })
        root.addView(controls)
        val extras = LinearLayout(this).apply { gravity=Gravity.CENTER; setPadding(0,6,0,0) }
        extras.addView(button("Criar toque WAV") { showRingtoneEditor() })
        extras.addView(button("Mini-player") { toggleMiniPlayer() })
        root.addView(extras)
        status = TextView(this).apply { text="Somente MP3 • Offline"; textSize=11f; setTextColor(0xff7e8794); gravity=Gravity.CENTER; setPadding(0,10,0,0) }
        root.addView(status)
        val end = View(this); root.addView(end, LinearLayout.LayoutParams(1,0,0.2f))
        frame.addView(root, FrameLayout.LayoutParams(-1,-1))
    }

    private fun button(label:String, action:()->Unit) = Button(this).apply {
        text=label; isAllCaps=false; textSize=13f; setTextColor(Color.WHITE)
        setBackgroundColor(0xff171c24); setOnClickListener { action() }
    }
    private fun fmt(sec:Int) = String.format(Locale.US,"%d:%02d",sec/60,sec%60)
    private fun toast(s:String) = Toast.makeText(this,s,Toast.LENGTH_SHORT).show()

    private fun scanFolder(uri:Uri) {
        albums.clear()
        val root=DocumentFile.fromTreeUri(this,uri) ?: return
        fun addFolder(dir:DocumentFile, label:String) {
            val files=dir.listFiles()
            val mp3=files.filter { it.isFile && it.name?.lowercase(Locale.ROOT)?.endsWith(".mp3")==true }
                .sortedBy { it.name?.lowercase(Locale.ROOT) }
            val image=files.firstOrNull { it.isFile && (it.name?.lowercase(Locale.ROOT)?.let { n -> n.endsWith(".jpg")||n.endsWith(".jpeg")||n.endsWith(".png")||n.endsWith(".webp") }==true) }?.uri
            if(mp3.isNotEmpty()) albums.add(Album(label,dir.uri,image,mp3.map { f ->
                val raw=f.name ?: "Faixa"
                Track(raw.replace(Regex("\\.mp3$",RegexOption.IGNORE_CASE),"").replace(Regex("^\\d+[ ._-]+"),"").replace('_',' '),f.uri)
            }.toMutableList()))
            files.filter { it.isDirectory }.forEach { addFolder(it,it.name ?: "CD") }
        }
        addFolder(root,root.name ?: "Minha coleção")
        albums.sortBy { it.name.lowercase(Locale.ROOT) }
        albumIndex=if(albums.isNotEmpty()) 0 else -1
        trackIndex=if(albumIndex>=0) 0 else -1
        refresh()
        if(albums.isNotEmpty()) load(0,0,false) else toast("Não encontrei arquivos MP3 nessa pasta.")
    }

    private fun refresh() {
        val total=albums.sumOf { it.tracks.size }
        status.text="${albums.size} CDs • $total faixas • MP3 offline"
        if(albumIndex>=0 && trackIndex>=0) {
            val a=albums[albumIndex]; title.text=a.tracks[trackIndex].title
            subtitle.text="${a.name} • Faixa ${trackIndex+1} de ${a.tracks.size}"
        }
    }

    private fun load(a:Int,t:Int,auto:Boolean) {
        if(a !in albums.indices || t !in albums[a].tracks.indices) return
        albumIndex=a; trackIndex=t
        try {
            artwork.setImageDrawable(null)
            albums[a].cover?.let { coverUri ->
                try { contentResolver.openInputStream(coverUri)?.use { artwork.setImageBitmap(BitmapFactory.decodeStream(it)) } } catch(_:Exception) {}
            }
            player?.release()
            player=MediaPlayer().apply {
                PlaybackHolder.player = this
                setDataSource(this@MainActivity,albums[a].tracks[t].uri)
                setOnPreparedListener { mp ->
                    attachEffects(mp.audioSessionId)
                    if(auto) {
                        mp.start()
                        startKeepAlive()
                    }
                    play.text=if(mp.isPlaying) "Ⅱ" else "▶"
                    seek.max=1000; refresh()
                }
                setOnCompletionListener { next(true) }
                setOnErrorListener { _,_,_ -> toast("Não foi possível reproduzir este MP3"); true }
                prepareAsync()
            }
            refresh()
        } catch(e:Exception) { toast("Erro ao abrir a faixa: ${e.localizedMessage}") }
    }

    private fun attachEffects(session:Int) {
        try {
            equalizer?.release(); loudness?.release()
            equalizer=Equalizer(0,session).apply { enabled=true }
            loudness=LoudnessEnhancer(session).apply { setTargetGain(0); enabled=true }
        } catch(_:Exception) {}
    }
    private fun togglePlayback() {
        val p=player
        if(p==null) { folderPicker.launch(null); return }
        try { if(p.isPlaying) { p.pause(); play.text="▶" } else { p.start(); startKeepAlive(); play.text="Ⅱ" } } catch(_:Exception) {}
    }
    private fun next(ended:Boolean) {
        if(albumIndex<0) return
        val a=albums[albumIndex]
        if(ended && mode==2) { load(albumIndex,trackIndex,true); return }
        if(mode==1 && a.tracks.size>1) {
            var n=Random.nextInt(a.tracks.size); if(n==trackIndex) n=(n+1)%a.tracks.size
            load(albumIndex,n,true); return
        }
        if(trackIndex+1<a.tracks.size) { load(albumIndex,trackIndex+1,true); return }
        if(mode==3 || (ended && repeatCd)) { load(albumIndex,0,true); return }
        if(autoNextCd && albums.size>1) load((albumIndex+1)%albums.size,0,true)
        else if(!ended && albums.size>1) load((albumIndex+1)%albums.size,0,true)
        else { play.text="▶" }
    }
    private fun previous() {
        if(albumIndex<0) return
        val p=player
        if((p?.currentPosition ?: 0)>3000) { p?.seekTo(0); return }
        if(trackIndex>0) load(albumIndex,trackIndex-1,true)
        else { val a=(albumIndex-1+albums.size)%albums.size; load(a,albums[a].tracks.lastIndex,true) }
    }
    private val updateClock=object:Runnable {
        override fun run() {
            val p=player
            if(p!=null) try {
                if(!dragging && p.duration>0) seek.progress=(p.currentPosition*1000/p.duration).coerceIn(0,1000)
                times.text="${fmt(p.currentPosition/1000)} / ${fmt(p.duration/1000)}"
            } catch(_:Exception) {}
            handler.postDelayed(this,500)
        }
    }

    private fun currentTrackUri(): Uri? = if(albumIndex in albums.indices && trackIndex in albums[albumIndex].tracks.indices) albums[albumIndex].tracks[trackIndex].uri else null

    private fun startKeepAlive() {
        val intent=Intent(this,PlaybackKeepAliveService::class.java)
        if(Build.VERSION.SDK_INT>=26) startForegroundService(intent) else startService(intent)
    }

    private fun showRingtoneEditor() {
        val uri=currentTrackUri()
        if(uri==null) { toast("Escolha uma música primeiro."); return }
        val duration=(player?.duration ?: 0).toLong()
        if(duration<=0) { toast("Aguarde a música carregar."); return }
        val panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(24,12,24,8) }
        val startLabel=TextView(this).apply { text="Início: 0,0 s"; setTextColor(Color.WHITE) }
        val endLabel=TextView(this).apply { text="Fim: ${minOf(30_000L,duration)/1000.0} s"; setTextColor(Color.WHITE) }
        val startBar=SeekBar(this).apply { max=duration.toInt(); progress=0 }
        val endBar=SeekBar(this).apply { max=duration.toInt(); progress=minOf(30_000L,duration).toInt() }
        startBar.setOnSeekBarChangeListener(simpleSeek { v ->
            if(v>=endBar.progress) startBar.progress=(endBar.progress-500).coerceAtLeast(0)
            startLabel.text="Início: ${"%.1f".format(Locale.US,startBar.progress/1000.0)} s"
        })
        endBar.setOnSeekBarChangeListener(simpleSeek { v ->
            if(v<=startBar.progress) endBar.progress=(startBar.progress+500).coerceAtMost(duration.toInt())
            endLabel.text="Fim: ${"%.1f".format(Locale.US,endBar.progress/1000.0)} s"
        })
        panel.addView(startLabel); panel.addView(startBar); panel.addView(endLabel); panel.addView(endBar)
        panel.addView(button("Usar posição atual como início") {
            startBar.progress=(player?.currentPosition ?: 0).coerceIn(0,duration.toInt())
            startLabel.text="Início: ${"%.1f".format(Locale.US,startBar.progress/1000.0)} s"
        })
        AlertDialog.Builder(this).setTitle("Criador de toque")
            .setMessage("Selecione o trecho que deseja exportar. O arquivo será salvo em WAV.")
            .setView(panel)
            .setNegativeButton("Cancelar",null)
            .setPositiveButton("Salvar WAV") { _,_ ->
                ringtoneStartMs=startBar.progress.toLong()
                ringtoneEndMs=endBar.progress.toLong()
                if(ringtoneEndMs-ringtoneStartMs<500) toast("Escolha um trecho de pelo menos 0,5 segundo.")
                else ringtonePicker.launch("Toque_${System.currentTimeMillis()}.wav")
            }.show()
    }

    private fun simpleSeek(change:(Int)->Unit)=object:SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s:SeekBar?,p:Int,u:Boolean) { if(u) change(p) }
        override fun onStartTrackingTouch(s:SeekBar?) {}
        override fun onStopTrackingTouch(s:SeekBar?) {}
    }

    private fun toggleMiniPlayer() {
        if(miniView!=null) { try { miniWindowManager?.removeView(miniView) } catch(_:Exception){}; miniView=null; return }
        if(!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            toast("Autorize 'Sobrepor a outros apps' e toque em Mini-player novamente.")
            return
        }
        val wm=getSystemService(WINDOW_SERVICE) as WindowManager
        val bar=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            setPadding(18,10,18,10); setBackgroundColor(0xee101820)
        }
        val name=TextView(this).apply { text=title.text; setTextColor(Color.WHITE); maxLines=1 }
        bar.addView(name,LinearLayout.LayoutParams(0,52,1f))
        bar.addView(button("▶ / Ⅱ") { togglePlayback(); name.text=title.text })
        bar.addView(button("×") { try{wm.removeView(bar)}catch(_:Exception){}; miniView=null })
        val type=if(Build.VERSION.SDK_INT>=26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val lp=WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.WRAP_CONTENT,type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT)
        lp.gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL; lp.y=80
        var downX=0f; var downY=0f; var initialX=0; var initialY=0
        bar.setOnTouchListener { _,event ->
            when(event.action) {
                MotionEvent.ACTION_DOWN -> { downX=event.rawX; downY=event.rawY; initialX=lp.x; initialY=lp.y; true }
                MotionEvent.ACTION_MOVE -> { lp.x=initialX+(event.rawX-downX).toInt(); lp.y=initialY+(event.rawY-downY).toInt(); try{wm.updateViewLayout(bar,lp)}catch(_:Exception){}; true }
                else -> false
            }
        }
        try { wm.addView(bar,lp); miniWindowManager=wm; miniView=bar } catch(e:Exception) { toast("Não foi possível abrir o mini-player.") }
    }

    private fun setMono(enabled:Boolean) {
        monoEnabled=enabled
        try {
            // Parâmetro de roteamento aceito por alguns fabricantes; outros ignoram.
            (getSystemService(AUDIO_SERVICE) as AudioManager).setParameters(if(enabled) "mono_output=true" else "mono_output=false")
            toast(if(enabled) "Solicitado áudio mono ao sistema." else "Solicitado áudio estéreo ao sistema.")
        } catch(_:Exception) { toast("Seu aparelho não oferece controle mono por este método.") }
    }


    private fun showAlbums() {
        if(albums.isEmpty()) { toast("Escolha uma pasta nas configurações."); return }
        val names=albums.map { "${it.name}  (${it.tracks.size} faixas)" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Meus CDs").setItems(names) { _,which ->
            val tracks=albums[which].tracks.map { it.title }.toTypedArray()
            AlertDialog.Builder(this).setTitle(albums[which].name).setItems(tracks) { _,track -> load(which,track,true) }
                .setNegativeButton("Voltar",null).show()
        }.setNegativeButton("Fechar",null).show()
    }
    private fun showSettings() {
        val opts=arrayOf(
            "Escolher pasta de CDs",
            "Áudio e equalização",
            "Temas e cores",
            "Repetir CD ao terminar: ${if(repeatCd)"Sim" else "Não"}",
            "Avançar para próximo CD: ${if(autoNextCd)"Sim" else "Não"}",
            "Áudio mono: ${if(monoEnabled)"Ligado" else "Desligado"}"
        )
        AlertDialog.Builder(this).setTitle("Configurações").setItems(opts) { _,which ->
            when(which) {
                0 -> folderPicker.launch(null)
                1 -> showEqualizer()
                2 -> showThemes()
                3 -> { repeatCd=!repeatCd; showSettings() }
                4 -> { autoNextCd=!autoNextCd; showSettings() }
                5 -> { setMono(!monoEnabled); showSettings() }
            }
        }.setNegativeButton("Fechar",null).show()
    }
    private fun showThemes() {
        AlertDialog.Builder(this).setTitle("Temas e cores").setItems(themes.map{it.first}.toTypedArray()) { _,i ->
            accent=themes[i].second; play.setBackgroundColor(accent); seek.progressTintList=android.content.res.ColorStateList.valueOf(accent)
            seek.thumbTintList=android.content.res.ColorStateList.valueOf(accent)
        }.show()
    }
    private fun showEqualizer() {
        val eq=equalizer
        if(eq==null) { toast("Inicie uma música para ativar a equalização."); return }
        val bands=(0 until eq.numberOfBands).toList()
        val labels=bands.map { b -> "${eq.getCenterFreq(b.toShort())/1000} kHz" }.toTypedArray()
        val layout=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(24,8,24,8) }
        val presets=eq.numberOfPresets
        if(presets>0) {
            val spinner=Spinner(this)
            spinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,(0 until presets).map { eq.getPresetName(it.toShort()) })
            spinner.onItemSelectedListener=object: android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(p:android.widget.AdapterView<*>?) {}
                override fun onItemSelected(p:android.widget.AdapterView<*>?,v:View?,pos:Int,id:Long) { try{eq.usePreset(pos.toShort())}catch(_:Exception){} }
            }
            layout.addView(spinner)
        }
        bands.forEachIndexed { i,b ->
            val row=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            row.addView(TextView(this).apply { text=labels[i]; setTextColor(Color.WHITE) })
            val range=eq.bandLevelRange
            row.addView(SeekBar(this).apply {
                max=(range[1]-range[0]).toInt(); progress=(eq.getBandLevel(b.toShort())-range[0]).toInt()
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s:SeekBar?,p:Int,u:Boolean) { if(u) eq.setBandLevel(b.toShort(),(p+range[0]).toShort()) }
                    override fun onStartTrackingTouch(s:SeekBar?) {}
                    override fun onStopTrackingTouch(s:SeekBar?) {}
                })
            }); layout.addView(row)
        }
        val boost=SeekBar(this).apply { max=1000; progress=0 }
        layout.addView(TextView(this).apply { text="Volume Booster (ganho extra)"; setTextColor(Color.WHITE) }); layout.addView(boost)
        boost.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s:SeekBar?,p:Int,u:Boolean) { try { loudness?.setTargetGain(p*10) } catch(_:Exception){} }
            override fun onStartTrackingTouch(s:SeekBar?) {}
            override fun onStopTrackingTouch(s:SeekBar?) {}
        })
        AlertDialog.Builder(this).setTitle("Áudio e equalização").setView(ScrollView(this).apply{addView(layout)})
            .setPositiveButton("OK",null).show()
    }
    override fun onDestroy() {
        handler.removeCallbacks(updateClock)
        try { miniView?.let { miniWindowManager?.removeView(it) } } catch(_:Exception) {}
        if(player?.isPlaying != true) {
            player?.release(); PlaybackHolder.player=null; equalizer?.release(); loudness?.release()
            try { startService(Intent(this,PlaybackKeepAliveService::class.java).setAction("STOP")) } catch(_:Exception) {}
        }
        super.onDestroy()
    }
}
