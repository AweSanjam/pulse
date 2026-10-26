package app.vitals.pulse.ai

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device coach: Qwen2.5-1.5B-Instruct (8-bit, LiteRT) through MediaPipe LLM Inference.
 * The model file is pushed once to the app's external files folder (see README).
 */
class Coach(private val context: Context) {

    val modelFile: File get() = File(context.getExternalFilesDir(null), MODEL_NAME)
    val installed get() = modelFile.exists() && modelFile.length() > 100_000_000
    private var engine: LlmInference? = null

    private suspend fun engine(): LlmInference = engine ?: withContext(Dispatchers.IO) {
        LlmInference.createFromOptions(
            context,
            LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelFile.absolutePath)
                .setMaxTokens(4096)
                .build(),
        ).also { engine = it }
    }

    /** Streams the answer as it is generated. */
    fun ask(question: String, dataContext: String): Flow<String> = callbackFlow {
        val llm = engine()
        val session = LlmInferenceSession.createFromOptions(
            llm,
            LlmInferenceSession.LlmInferenceSessionOptions.builder().setTopK(40).setTemperature(0.6f).build(),
        )
        val prompt = buildString {
            append("<|im_start|>system\n")
            append(SYSTEM)
            append("\n\n")
            append(dataContext)
            append("<|im_end|>\n<|im_start|>user\n")
            append(question)
            append("<|im_end|>\n<|im_start|>assistant\n")
        }
        session.addQueryChunk(prompt)
        val sb = StringBuilder()
        session.generateResponseAsync { partial, done ->
            sb.append(partial)
            trySend(sb.toString())
            if (done) close()
        }
        awaitClose { session.close() }
    }.flowOn(Dispatchers.Default)

    fun close() {
        engine?.close()
        engine = null
    }

    companion object {
        const val MODEL_NAME = "qwen2.5-1.5b-q8.task"
        private const val SYSTEM =
            "You are a concise sleep and recovery coach inside a WHOOP-style app. Answer only from the FACTS below and quote their numbers; never invent numbers. " +
                "Recovery is 0-100 (67+ green, 34-66 yellow, <34 red). Strain is 0-21. Give 2-4 short, specific sentences " +
                "with numbers from the data. You are not a doctor; suggest seeing one only for persistent abnormal readings."
    }
}
