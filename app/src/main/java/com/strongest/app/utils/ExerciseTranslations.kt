package com.strongest.app.utils

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.strongest.app.data.model.Exercise
import org.json.JSONObject
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap

/** A built-in exercise's description and instructions in one language. */
data class ExerciseTexts(val description: String, val instructions: String)

/**
 * Translated descriptions and instructions of the built-in exercises. Names stay English, and the
 * English texts stay in ExerciseSeedData and the database; this only swaps what the exercise detail
 * screen shows.
 *
 * Each language is one file, assets/exercise_translations/<language>.json, keyed by exercise id:
 * `{ "230": { "description": "…", "instructions": "…" } }`. Anything missing (the file, an exercise
 * or one of its fields) falls back to English, so a language can be translated a part at a time.
 */
object ExerciseTranslations {

    private const val DIR = "exercise_translations"

    // language -> id -> texts; an empty map when the language has no file.
    private val loaded = ConcurrentHashMap<String, Map<Long, Map<String, String>>>()

    /** [exercise]'s texts in [language], English where no translation exists. */
    fun textsFor(context: Context, exercise: Exercise, language: String): ExerciseTexts {
        if (exercise.isCustom || language == "en") return ExerciseTexts(exercise.description, exercise.instructions)
        return merge(exercise, loaded.getOrPut(language) { load(context, language) })
    }

    /** [exercise]'s texts from [translations], each field falling back to English on its own. */
    internal fun merge(exercise: Exercise, translations: Map<Long, Map<String, String>>): ExerciseTexts {
        if (exercise.isCustom) return ExerciseTexts(exercise.description, exercise.instructions)
        val translated = translations[exercise.id]
        return ExerciseTexts(
            description = translated?.get("description")?.takeIf { it.isNotBlank() } ?: exercise.description,
            instructions = translated?.get("instructions")?.takeIf { it.isNotBlank() } ?: exercise.instructions
        )
    }

    private fun load(context: Context, language: String): Map<Long, Map<String, String>> = try {
        context.assets.open("$DIR/$language.json").bufferedReader().use { parse(it.readText()) }
    } catch (_: FileNotFoundException) {
        emptyMap()
    }

    /** Reads one language file. Keys that aren't exercise ids, and fields other than the two texts, are ignored. */
    internal fun parse(json: String): Map<Long, Map<String, String>> {
        val root = JSONObject(json)
        val result = HashMap<Long, Map<String, String>>()
        for (key in root.keys()) {
            val id = key.toLongOrNull() ?: continue
            val entry = root.optJSONObject(key) ?: continue
            result[id] = listOf("description", "instructions")
                .filter { entry.has(it) }
                .associateWith { entry.getString(it) }
        }
        return result
    }
}

/** [exercise]'s description and instructions in the app's current language. */
@Composable
fun rememberExerciseTexts(exercise: Exercise): ExerciseTexts {
    val context = LocalContext.current
    val language = LocalConfiguration.current.locales[0].language
    return remember(exercise, language) { ExerciseTranslations.textsFor(context, exercise, language) }
}
