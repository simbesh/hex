package ly.anoma.hex.remote

import ly.anoma.hex.speech.DictationPlace
import ly.anoma.hex.speech.DictationTimes
import ly.anoma.hex.speech.Heard
import ly.anoma.hex.speech.Recognizer
import ly.anoma.hex.speech.SpeechOptions
import java.util.concurrent.atomic.AtomicLong

/** Remote choices are captured with the recording's options. Disabling the lab never redirects
 * an already recorded clip to a different machine. Local weights load only on an allowed fallback. */
internal class RemoteSpeech(private val local: Recognizer) : Recognizer {
    companion object {
        /** Speech requested by another app must remain on this device, even while paired. */
        fun optionsFor(place: DictationPlace, options: SpeechOptions): SpeechOptions = when (place) {
            DictationPlace.Recognizer, DictationPlace.SpeechRequest -> options.copy(remote = null)
            DictationPlace.Home, DictationPlace.Keyboard, DictationPlace.QuickSettings -> options
        }
    }

    private val abandoned = AtomicLong(-1)
    @Volatile private var active: Pair<Long, RemoteClient>? = null
    @Volatile private var localJob = -1L

    override fun prepare(options: SpeechOptions) = if (options.remote == null) local.prepare(options) else false

    override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
        val target = options.remote ?: return decodeLocal(pcm, count, options, job)
        try {
            if (abandoned.get() == job) throw RemoteFailure(RemoteProblem.Cancelled)
            if (target.token.isBlank()) throw RemoteFailure(RemoteProblem.Storage)
            val remote = RemoteClient(RemoteEndpoint.parse(target.address, target.allowHttp))
            active = job to remote
            if (abandoned.get() == job) { remote.cancel(); throw RemoteFailure(RemoteProblem.Cancelled) }
            val transcript = remote.transcribe(target.token, pcm, count)
            if (abandoned.get() == job) throw RemoteFailure(RemoteProblem.Cancelled)
            return Heard(transcript.text, "Transcribed on ${target.name}", processed = true, raw = transcript.raw)
        } catch (error: RemoteFailure) {
            if (error.problem == RemoteProblem.Cancelled || abandoned.get() == job) throw RemoteFailure(RemoteProblem.Cancelled)
            if (!target.fallback) throw error
            val heard = decodeLocal(pcm, count, options, job)
            return Heard(heard.text, "Computer unavailable. Transcribed on this device.", heard.spoken)
        } finally { active = null }
    }

    private fun decodeLocal(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
        localJob = job
        if (abandoned.get() == job) throw RemoteFailure(RemoteProblem.Cancelled)
        return local.decode(pcm, count, options, job)
    }
    override fun abort(job: Long) {
        abandoned.set(job)
        active?.takeIf { it.first == job }?.second?.cancel()
        local.abort(job)
    }
    override fun spent(job: Long) = if (localJob == job) local.spent(job) else null
    override fun timed(times: DictationTimes, options: SpeechOptions) = local.timed(times, options)
}
