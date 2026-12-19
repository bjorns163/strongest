package com.strongest.app.utils

import android.content.Context
import android.content.res.Configuration
import com.strongest.app.R
import java.util.Locale

/**
 * The name a finished workout gets when its routine is renamed from [oldRoutineName] to
 * [newRoutineName]: the names the app generated ("Morning Push", or just "Push") follow the routine,
 * a name the user typed stays as it is.
 */
fun renamedWorkoutName(
    workoutName: String?,
    oldRoutineName: String,
    newRoutineName: String,
    formats: Collection<String>
): String? {
    if (workoutName == oldRoutineName) return newRoutineName
    for (format in formats) {
        if (workoutName == format.format(oldRoutineName)) return format.format(newRoutineName)
    }
    return workoutName
}

/**
 * The "Morning %1$s" style formats routine workouts are named with, in every language the app has,
 * so a workout started before a language switch is still recognised.
 */
fun routineWorkoutNameFormats(context: Context): Set<String> {
    val ids = listOf(
        R.string.routine_workout_name_morning,
        R.string.routine_workout_name_afternoon,
        R.string.routine_workout_name_evening
    )
    val tags = AppLanguage.entries.mapNotNull { it.tag }
    return tags.flatMapTo(mutableSetOf()) { tag ->
        val config = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(tag))
        }
        val resources = context.createConfigurationContext(config).resources
        ids.map { resources.getString(it) }
    }
}
