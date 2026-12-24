package br.com.wl.meuplayer

import android.content.ContentResolver
import android.net.Uri
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodifica a faixa de áudio usando o codec do Android e grava PCM WAV.
 * O recorte é feito pelo timestamp do fluxo decodificado.
 */
object WavExporter {
    fun export(resolver: ContentResolver, source: Uri, destination: Uri, startMs: Long, endMs: Long) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        resolver.openFileDescriptor(source, "r")!!.use { pfd ->
            extractor.setDataSource(pfd.fileDescriptor)
            var audioTrack = -1
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { audioTrack=i; break }
            }
            require(audioTrack >= 0) { "O arquivo não contém uma faixa de áudio." }
            extractor.selectTrack(audioTrack)
            val inputFormat = extractor.getTrackFormat(audioTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec!!.configure(inputFormat, null, null, 0)
            codec!!.start()
            val out = resolver.openOutputStream(destination, "w") ?: error("Não foi possível criar o WAV.")
            out.use { stream ->
                val pcm = ByteArrayOutputStream()
                var totalBytes = 0L
                var inputDone = false
                var outputDone = false
                var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val info = MediaCodec.BufferInfo()
                while (!outputDone) {
                    if (!inputDone) {
                        val inIndex = codec!!.dequeueInputBuffer(10000)
                        if (inIndex >= 0) {
                            val buffer = codec!!.getInputBuffer(inIndex)!!
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec!!.queueInputBuffer(inIndex,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val pts = extractor.sampleTime
                                codec!!.queueInputBuffer(inIndex,0,size,pts,0)
                                extractor.advance()
                            }
                        }
                    }
                    when (val outIndex = codec!!.dequeueOutputBuffer(info,10000)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f=codec!!.outputFormat
                            if(f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if(f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if(outIndex >= 0) {
                            val buffer=codec!!.getOutputBuffer(outIndex)!!
                            if(info.size > 0) {
                                val ptsMs=info.presentationTimeUs/1000
                                val from=maxOf(startMs,ptsMs)
                                val to=minOf(endMs,ptsMs + ((info.size.toLong()*1000)/(sampleRate.toLong()*channels*2)).coerceAtLeast(1))
                                if(to>from) {
                                    val bytesPerMs=sampleRate.toLong()*channels*2/1000.0
                                    val startByte=(((from-ptsMs)*bytesPerMs).toInt()).coerceIn(0,info.size)
                                    val endByte=(((to-ptsMs)*bytesPerMs).toInt()).coerceIn(startByte,info.size)
                                    val alignedStart=startByte-(startByte%(channels*2))
                                    val alignedEnd=endByte-(endByte%(channels*2))
                                    if(alignedEnd>alignedStart) {
                                        val chunk=ByteArray(alignedEnd-alignedStart)
                                        buffer.position(info.offset+alignedStart); buffer.limit(info.offset+alignedEnd); buffer.get(chunk)
                                        pcm.write(chunk); totalBytes+=chunk.size
                                    }
                                }
                            }
                            if((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) outputDone=true
                            codec!!.releaseOutputBuffer(outIndex,false)
                            if(info.size==0 && inputDone) outputDone=true
                        }
                    }
                }
                require(totalBytes>0) { "O trecho selecionado não contém áudio." }
                stream.write(wavHeader(totalBytes,sampleRate,channels))
                pcm.writeTo(stream)
            }
        }
        codec?.stop(); codec?.release(); extractor.release()
    }

    private fun wavHeader(dataSize:Long, rate:Int, channels:Int):ByteArray {
        val b=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt((36+dataSize).toInt()); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(channels.toShort())
        b.putInt(rate); b.putInt(rate*channels*2); b.putShort((channels*2).toShort()); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataSize.toInt())
        return b.array()
    }
}
