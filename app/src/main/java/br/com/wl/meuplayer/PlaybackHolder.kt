package br.com.wl.meuplayer

import android.media.MediaPlayer

/** Mantém a instância de áudio viva enquanto o serviço em primeiro plano mantém o processo ativo. */
object PlaybackHolder {
    var player: MediaPlayer? = null
}
