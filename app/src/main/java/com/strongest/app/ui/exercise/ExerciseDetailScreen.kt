package com.strongest.app.ui.exercise

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.strongest.app.data.model.Equipment
import com.strongest.app.data.model.ExerciseType
import com.strongest.app.data.model.MuscleGroup
import com.strongest.app.data.repository.OneRmFormula
import com.strongest.app.data.repository.WeightUnit
import com.strongest.app.ui.navigation.AddWarmUpSetsRequest
import com.strongest.app.ui.navigation.WarmUpSetSpec
import com.strongest.app.utils.formatDecimal
import com.strongest.app.utils.WarmUpCalculator
import com.strongest.app.utils.parseDecimalInput
import com.strongest.app.utils.OneRepMaxCalculator
import com.strongest.app.utils.SettingsEntryPoint
import com.strongest.app.utils.formatDuration
import com.strongest.app.utils.formatWeightForDisplay
import com.strongest.app.utils.kgToDisplay
import com.strongest.app.utils.rememberExerciseTexts
import com.strongest.app.utils.rememberWeightUnit
import com.strongest.app.utils.weightUnitLabel
import coil3.compose.SubcomposeAsyncImage
import dagger.hilt.android.EntryPointAccessors
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.strongest.app.R
import com.strongest.app.ui.components.label
import com.strongest.app.utils.filterDecimalInput
import com.strongest.app.utils.rememberLocalizedDateFormat
import java.util.Date
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExerciseDetailScreen(
    exerciseId: Long,
    onBack: () -> Unit,
    viewModel: ExerciseDetailViewModel = hiltViewModel(),
    workoutExerciseId: Long? = null,
    routineExerciseId: Long? = null,
    onAddWarmUpSets: (AddWarmUpSetsRequest) -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    var showEditDialog by remember { mutableStateOf(value = false) }
    var showDeleteConfirm by remember { mutableStateOf(value = false) }

    LaunchedEffect(exerciseId) {
        viewModel.loadExercise(exerciseId)
    }

    Scaffold(
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Default.ArrowBack, stringResource(R.string.back))
                }
                Text(
                    text = stringResource(R.string.exercise_details),
                    style = MaterialTheme.typography.titleLarge
                )
                if (state.exercise?.isCustom == true) {
                    Row {
                        IconButton(onClick = { showEditDialog = true }) {
                            Icon(Icons.Default.Edit, stringResource(R.string.edit_exercise))
                        }
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(
                                Icons.Default.Delete,
                                stringResource(R.string.delete_exercise),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.size(48.dp))
                }
            }
        }
    ) { padding ->
        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else if (state.exercise != null) {
            ExerciseDetailContent(
                exercise = state.exercise!!,
                history = state.history,
                totalSets = state.totalSets,
                totalWorkouts = state.totalWorkouts,
                maxWeight = state.maxWeight,
                noteText = state.noteText,
                rpeTrackingEnabled = state.rpeTrackingEnabled,
                warmUpSetCount = state.warmUpSetCount,
                onWarmUpSetCountChange = viewModel::setWarmUpSetCount,
                workoutExerciseId = workoutExerciseId,
                routineExerciseId = routineExerciseId,
                onAddWarmUpSets = onAddWarmUpSets,
                onSaveNote = { viewModel.saveNote(it) },
                modifier = Modifier.padding(padding)
            )
        }
    }

    if ((showEditDialog) && state.exercise != null) {
        EditExerciseDialog(
            exercise = state.exercise!!,
            onDismiss = { showEditDialog = false },
        ) { name, muscleGroup, equipment, type, instructions ->
            viewModel.updateExercise(name, muscleGroup, equipment, type, instructions)
            showEditDialog = false
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.delete_exercise_title)) },
            text = { Text(stringResource(R.string.delete_exercise_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    viewModel.deleteExercise(onBack)
                }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
fun ExerciseDetailContent(
    exercise: com.strongest.app.data.model.Exercise,
    history: List<com.strongest.app.data.db.ExerciseHistoryEntry>,
    totalSets: Int,
    totalWorkouts: Int,
    maxWeight: Float,
    noteText: String,
    rpeTrackingEnabled: Boolean = false,
    modifier: Modifier = Modifier,
    onSaveNote: (String) -> Unit = {},
    warmUpSetCount: Int = 3,
    onWarmUpSetCountChange: (Int) -> Unit = {},
    workoutExerciseId: Long? = null,
    routineExerciseId: Long? = null,
    onAddWarmUpSets: (AddWarmUpSetsRequest) -> Unit = {},
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val isCardio = exercise.muscleGroup == com.strongest.app.data.model.MuscleGroup.CARDIO
    val tabs = buildList {
        add(R.string.tab_details to Icons.Default.Info)
        add(R.string.history to Icons.AutoMirrored.Filled.ShowChart)
        if (!isCardio) {
            add(R.string.tab_1rm to Icons.Default.Calculate)
            add(R.string.tab_warm_up to Icons.Default.LocalFireDepartment)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SecondaryScrollableTabRow(
            selectedTabIndex = selectedTab,
            edgePadding = 16.dp
        ) {
            tabs.forEachIndexed { index, (title, icon) ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = { Text(stringResource(title)) },
                    icon = { Icon(imageVector = icon, contentDescription = null) }
                )
            }
        }

        val bestWorkingSet = history
            .filter { it.setType != com.strongest.app.data.model.SetType.WARM_UP }
            .maxByOrNull { it.weightKg }
            ?: history.maxByOrNull { it.weightKg }
        val initialWeightKg = bestWorkingSet?.weightKg ?: maxWeight
        val initialReps = bestWorkingSet?.reps ?: 0

        when (tabs[selectedTab].first) {
            R.string.tab_details -> DetailsTab(exercise = exercise, noteText = noteText, onSaveNote = onSaveNote)
            R.string.history -> HistoryTab(history, totalSets, totalWorkouts, maxWeight, rpeTrackingEnabled, isCardio = isCardio)
            R.string.tab_1rm -> OneRmTab(initialWeightKg = initialWeightKg, initialReps = initialReps)
            R.string.tab_warm_up -> WarmupTab(
                initialWeightKg = initialWeightKg,
                initialReps = initialReps,
                warmUpSetCount = warmUpSetCount,
                onWarmUpSetCountChange = onWarmUpSetCountChange,
                addWarmUpSetsLabel = stringResource(
                    when {
                        workoutExerciseId != null -> R.string.add_warm_up_sets_to_workout
                        routineExerciseId != null -> R.string.add_warm_up_sets_to_routine
                        else -> R.string.add_warm_up_sets
                    }
                ),
                addWarmUpSetsAction = when {
                    workoutExerciseId != null -> { sets ->
                        onAddWarmUpSets(AddWarmUpSetsRequest(workoutExerciseId = workoutExerciseId, sets = sets))
                    }
                    routineExerciseId != null -> { sets ->
                        onAddWarmUpSets(AddWarmUpSetsRequest(routineExerciseId = routineExerciseId, sets = sets))
                    }
                    else -> null
                }
            )
        }
    }
}

@Composable
fun DetailsTab(
    exercise: com.strongest.app.data.model.Exercise,
    noteText: String,
    onSaveNote: (String) -> Unit
) {
    var showNoteDialog by remember { mutableStateOf(false) }
    var editNoteText by remember { mutableStateOf(noteText) }
    // Description and instructions in the app's language; names stay English.
    val texts = rememberExerciseTexts(exercise)

    LaunchedEffect(noteText) {
        editNoteText = noteText
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            ExerciseImage(exercise.id, exercise.name)
        }

        item {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = exercise.name,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = exercise.muscleGroup.label(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(
                            horizontal = 8.dp,
                            vertical = 2.dp
                        )
                    )
                    Text(
                        text = "\u2022",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = exercise.equipment.label(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "\u2022",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = exercise.type.label(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (exercise.secondaryMuscles.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.also_works,
                            exercise.secondaryMuscles.map { it.label() }.joinToString(" • ")
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (texts.description.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.description),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = texts.description,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }

        if (texts.instructions.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.how_to_perform),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        parseInstructionSteps(texts.instructions).forEachIndexed { index, step ->
                            Row(
                                modifier = Modifier.padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "${index + 1}.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = step,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                onClick = { showNoteDialog = true },
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Edit,
                        null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.my_note),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        if (noteText.isNotEmpty()) {
                            Text(
                                text = noteText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.tap_to_add_note),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNoteDialog) {
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            title = { Text(stringResource(R.string.my_note)) },
            text = {
                OutlinedTextField(
                    value = editNoteText,
                    onValueChange = { editNoteText = it },
                    label = { Text(stringResource(R.string.note)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 6
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onSaveNote(editNoteText)
                    showNoteDialog = false
                }) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showNoteDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditExerciseDialog(
    exercise: com.strongest.app.data.model.Exercise,
    onDismiss: () -> Unit,
    onSave: (String, MuscleGroup, Equipment, ExerciseType, String) -> Unit
) {
    var name by remember { mutableStateOf(exercise.name) }
    var selectedMuscleGroup by remember { mutableStateOf(exercise.muscleGroup) }
    var selectedEquipment by remember { mutableStateOf(exercise.equipment) }
    var selectedType by remember { mutableStateOf(exercise.type) }
    var instructions by remember { mutableStateOf(exercise.instructions) }
    var muscleExpanded by remember { mutableStateOf(false) }
    var equipmentExpanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_exercise_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.exercise_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                ExposedDropdownMenuBox(
                    expanded = muscleExpanded,
                    onExpandedChange = { muscleExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedMuscleGroup.label(),
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.muscle_group)) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = muscleExpanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors()
                    )
                    ExposedDropdownMenu(
                        expanded = muscleExpanded,
                        onDismissRequest = { muscleExpanded = false }
                    ) {
                        MuscleGroup.entries.forEach { group ->
                            DropdownMenuItem(
                                text = { Text(group.label()) },
                                onClick = {
                                    selectedMuscleGroup = group
                                    muscleExpanded = false
                                }
                            )
                        }
                    }
                }

                ExposedDropdownMenuBox(
                    expanded = equipmentExpanded,
                    onExpandedChange = { equipmentExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedEquipment.label(),
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.equipment)) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = equipmentExpanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors()
                    )
                    ExposedDropdownMenu(
                        expanded = equipmentExpanded,
                        onDismissRequest = { equipmentExpanded = false }
                    ) {
                        Equipment.entries.forEach { eq ->
                            DropdownMenuItem(
                                text = { Text(eq.label()) },
                                onClick = {
                                    selectedEquipment = eq
                                    equipmentExpanded = false
                                }
                            )
                        }
                    }
                }

                ExerciseTypeField(
                    type = selectedType,
                    onTypeChange = { selectedType = it }
                )

                OutlinedTextField(
                    value = instructions,
                    onValueChange = { instructions = it },
                    label = { Text(stringResource(R.string.instructions_optional)) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onSave(
                            name.trim(),
                            selectedMuscleGroup,
                            selectedEquipment,
                            selectedType,
                            instructions.trim()
                        )
                    }
                },
                enabled = name.isNotBlank()
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

/**
 * Splits an exercise's [Exercise.instructions] text into individual numbered steps.
 *
 * Authoring in the seed data:
 *  - Easiest: write each step as its own sentence ending with a period, e.g.
 *    "Lie on your back on the bench. Hold the weights straight above you. Move them out to your sides."
 *  - For full control (steps that themselves contain periods or commas), separate steps with
 *    a newline (\n) instead. Any leading "1." / "2)" numbering the author types is stripped.
 *
 * Splitting on sentences only breaks after a period followed by whitespace, so decimals like
 * "2.5 kg" stay inside a single step.
 */
private fun parseInstructionSteps(raw: String): List<String> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return emptyList()
    val rawSteps = if (trimmed.contains('\n')) {
        trimmed.split('\n')
    } else {
        Regex("(?<=\\.)\\s+").split(trimmed)
    }
    return rawSteps
        .map { it.trim().replaceFirst(Regex("^\\d+[.)]\\s*"), "").trim() }
        .filter { it.isNotBlank() }
}

@Composable
fun ExerciseImage(exerciseId: Long, exerciseName: String) {
    ExerciseMovementImage(
        exerciseId = exerciseId,
        contentDescription = exerciseName,
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
    )
    HorizontalDivider()
}

@Composable
fun HistoryTab(
    history: List<com.strongest.app.data.db.ExerciseHistoryEntry>,
    totalSets: Int,
    totalWorkouts: Int,
    maxWeight: Float,
    rpeTrackingEnabled: Boolean = false,
    isCardio: Boolean = false,
) {
    val weightUnit by rememberWeightUnit()
    val dateFormat = rememberLocalizedDateFormat("MMMdyyyy")

    LazyColumn(
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                StatCard(
                    label = stringResource(R.string.total_sets),
                    value = totalSets.toString(),
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    label = stringResource(R.string.progress_metric_workouts),
                    value = totalWorkouts.toString(),
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    label = stringResource(if (isCardio) R.string.max_level else R.string.max_weight),
                    value = if (isCardio) {
                        formatWeightForDisplay(maxWeight, weightUnit)
                    } else {
                        "${formatWeightForDisplay(maxWeight, weightUnit)} ${weightUnitLabel(weightUnit)}"
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (history.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.DateRange,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.no_history_yet),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.no_history_yet_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                }
            }
        } else {
            items(
                history.groupBy { it.workoutDate }
                    .toList()
                    .sortedByDescending { it.first }
            ) { (date, entries) ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = dateFormat.format(Date(date)),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = pluralStringResource(R.plurals.set_count, entries.size, entries.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(4.dp))
                        entries.forEach { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (entry.setType == com.strongest.app.data.model.SetType.WARM_UP) {
                                        Icon(
                                            imageVector = Icons.Default.LocalFireDepartment,
                                            contentDescription = stringResource(R.string.warm_up_set),
                                            tint = MaterialTheme.colorScheme.tertiary,
                                            modifier = Modifier
                                                .padding(end = 4.dp)
                                                .size(14.dp)
                                        )
                                    }
                                    Text(
                                        text = if (isCardio) {
                                            formatWeightForDisplay(entry.weightKg, weightUnit)
                                        } else {
                                            "${formatWeightForDisplay(entry.weightKg, weightUnit)} ${weightUnitLabel(weightUnit)}"
                                        },
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                                Text(
                                    text = if (isCardio) {
                                        formatDuration(entry.reps)
                                    } else {
                                        pluralStringResource(R.plurals.times_reps, entry.reps, entry.reps)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                // Cardio sets carry no RPE, so the column stays out of their history too.
                                if (rpeTrackingEnabled && !isCardio && entry.rpe != null) {
                                    Text(
                                        text = stringResource(R.string.rpe_value, formatDisplayValue(entry.rpe)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                entry.routineName?.let { routineName ->
                                    Text(
                                        text = routineName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Calculated estimates (1RM, rep maxes) to one decimal; entered weights use [formatDecimal]. */
private fun formatDisplayValue(value: Float): String = formatDecimal(value, maxDecimals = 1)

@Composable
fun OneRmTab(initialWeightKg: Float, initialReps: Int) {
    val weightUnit by rememberWeightUnit()
    val unitLabel = weightUnitLabel(weightUnit)
    val context = LocalContext.current
    val settingsRepo = remember {
        EntryPointAccessors.fromApplication(context, SettingsEntryPoint::class.java).settingsRepository()
    }
    val appSettings by settingsRepo.settingsFlow.collectAsState(initial = null)
    val formula = appSettings?.oneRmFormula ?: OneRmFormula.EPLEY

    var weightText by remember(weightUnit, initialWeightKg) {
        mutableStateOf(
            if (initialWeightKg > 0f) formatDecimal(kgToDisplay(initialWeightKg, weightUnit)) else ""
        )
    }
    var repsText by remember(initialReps) {
        mutableStateOf(if (initialReps > 0) initialReps.toString() else "")
    }

    val weight = parseDecimalInput(weightText) ?: 0f
    val reps = repsText.toIntOrNull() ?: 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.estimated_one_rep_max),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(
                R.string.formula_change_in_settings,
                when (formula) {
                    OneRmFormula.EPLEY -> stringResource(R.string.formula_epley)
                    OneRmFormula.BRZYCKI -> stringResource(R.string.formula_brzycki)
                    OneRmFormula.BOTH -> stringResource(R.string.formula_both_short)
                }
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = weightText,
                onValueChange = { input -> weightText = filterDecimalInput(input) },
                label = { Text(stringResource(R.string.weight_with_unit, unitLabel)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = repsText,
                onValueChange = { input -> repsText = input.filter { it.isDigit() } },
                label = { Text(stringResource(R.string.reps)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (weight <= 0f || reps <= 0) {
            Text(
                text = stringResource(R.string.one_rm_enter_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Column
        }

        val epley = OneRepMaxCalculator.epley(weight, reps)
        val brzycki = OneRepMaxCalculator.brzycki(weight, reps)
        val oneRm = when (formula) {
            OneRmFormula.EPLEY -> epley
            OneRmFormula.BRZYCKI -> brzycki
            OneRmFormula.BOTH -> (epley + brzycki) / 2f
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "${formatDisplayValue(oneRm)} $unitLabel",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = stringResource(R.string.estimated_1rm),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                if (formula == OneRmFormula.BOTH) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            R.string.epley_brzycki_values,
                            "${formatDisplayValue(epley)} $unitLabel",
                            "${formatDisplayValue(brzycki)} $unitLabel"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.weight_you_can_do_for),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.rep_max_table_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))

        for (targetReps in 1..12) {
            val w = when (formula) {
                OneRmFormula.EPLEY -> oneRm / (1f + targetReps / 30f)
                OneRmFormula.BRZYCKI -> oneRm * (37f - targetReps) / 36f
                OneRmFormula.BOTH -> {
                    val e = oneRm / (1f + targetReps / 30f)
                    val b = oneRm * (37f - targetReps) / 36f
                    (e + b) / 2f
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = pluralStringResource(R.plurals.rep_count, targetReps, targetReps),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${formatDisplayValue(w)} $unitLabel",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun WarmupTab(
    initialWeightKg: Float,
    initialReps: Int,
    warmUpSetCount: Int = 3,
    onWarmUpSetCountChange: (Int) -> Unit = {},
    addWarmUpSetsAction: ((List<WarmUpSetSpec>) -> Unit)? = null,
    addWarmUpSetsLabel: String = stringResource(R.string.add_warm_up_sets)
) {
    val weightUnit by rememberWeightUnit()
    val unitLabel = weightUnitLabel(weightUnit)
    val useKg = weightUnit == WeightUnit.KG

    var workingText by remember(weightUnit, initialWeightKg) {
        mutableStateOf(
            if (initialWeightKg > 0f) formatDecimal(kgToDisplay(initialWeightKg, weightUnit)) else ""
        )
    }
    var repsText by remember(initialReps) {
        mutableStateOf(if (initialReps > 0) initialReps.toString() else "")
    }
    var sliderCount by remember(warmUpSetCount) { mutableIntStateOf(warmUpSetCount.coerceIn(1, 4)) }

    val working = parseDecimalInput(workingText) ?: 0f
    val reps = repsText.toIntOrNull() ?: 0
    val increment = if (useKg) 2.5f else 5f

    // A light working weight cannot support the full scheme — steps round down onto each other or
    // onto the working weight itself. Cap the picker at what is actually reachable so the user
    // cannot ask for 4 and silently get 2. Before a weight is entered there is nothing to cap
    // against, so the whole range stays available.
    val hasInput = working > 0f && reps > 0
    val maxSets = if (hasInput) {
        WarmUpCalculator.maxAchievable(working, reps, increment)
    } else {
        WarmUpCalculator.MAX_SETS
    }
    val count = sliderCount.coerceIn(1, maxSets.coerceAtLeast(1))

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.warm_up_sets),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.warm_up_explanation),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = workingText,
                onValueChange = { input -> workingText = filterDecimalInput(input) },
                label = { Text(stringResource(R.string.working_with_unit, unitLabel)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = repsText,
                onValueChange = { input -> repsText = input.filter { it.isDigit() } },
                label = { Text(stringResource(R.string.reps)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = stringResource(R.string.number_of_warm_up_sets),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        if (maxSets >= 2) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "1",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // SliderState ignores later constructor args, so rebuild it when the range changes
                // or a new count is saved.
                val sliderState = remember(maxSets, warmUpSetCount) {
                    SliderState(
                        value = count.toFloat(),
                        steps = (maxSets - 2).coerceAtLeast(0),
                        trackRange = 1f..maxSets.toFloat()
                    )
                }
                Slider(
                    state = sliderState,
                    onValueChange = {
                        sliderState.value = it
                        sliderCount = it.roundToInt().coerceIn(1, maxSets)
                    },
                    onValueChangeFinished = { onWarmUpSetCountChange(sliderCount) },
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = maxSets.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(
            text = when {
                maxSets == 0 -> stringResource(R.string.warm_up_too_light)
                maxSets == 1 -> stringResource(R.string.warm_up_only_one)
                else -> pluralStringResource(R.plurals.warm_up_set_count, count, count)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (hasInput && maxSets in 1 until WarmUpCalculator.MAX_SETS) {
            Text(
                text = stringResource(R.string.warm_up_lighter_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (working <= 0f || reps <= 0) {
            Text(
                text = stringResource(R.string.warm_up_enter_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Column
        }

        val warmUps = WarmUpCalculator.suggest(working, reps, increment, count)
        val sets = warmUps.map { Triple(it.weight, it.reps, false) } + Triple(working, reps, true)

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                sets.forEachIndexed { idx, (w, r, isWorking) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isWorking) stringResource(R.string.working_set) else stringResource(R.string.warm_up_n, idx + 1),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isWorking) FontWeight.Bold else FontWeight.Normal,
                            color = if (isWorking) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${formatDecimal(w)} $unitLabel × $r",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isWorking) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                    if (idx < sets.lastIndex) HorizontalDivider()
                }
            }
        }

        if (addWarmUpSetsAction != null && warmUps.isNotEmpty()) {
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = {
                    addWarmUpSetsAction(
                        sets.filter { !it.third }.map { WarmUpSetSpec(it.first, it.second) }
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.LocalFireDepartment,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(addWarmUpSetsLabel)
            }
        }
    }
}

@Composable
fun StatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
    ) {
        Column(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
