package app.vitals.pulse.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import kotlin.reflect.KClass

/** Reads what the Mobvoi Health app writes to Health Connect (HR, sleep stages, SpO2, steps, workouts...). */
class HealthConnectRepo(private val context: Context) {

    val available get() = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    private val types: List<KClass<out Record>> = listOf(
        HeartRateRecord::class, RestingHeartRateRecord::class, HeartRateVariabilityRmssdRecord::class,
        SleepSessionRecord::class, OxygenSaturationRecord::class, RespiratoryRateRecord::class,
        StepsRecord::class, ExerciseSessionRecord::class, ActiveCaloriesBurnedRecord::class,
    )
    val permissions: Set<String> =
        types.map { HealthPermission.getReadPermission(it) }.toSet() + HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY +
            // Lets the sync service re-read while the app is closed, so the watch and tablet stay current.
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

    suspend fun granted(): Set<String> = client.permissionController.getGrantedPermissions()

    private suspend fun <T : Record> readAll(type: KClass<T>, from: Instant, to: Instant): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val resp = client.readRecords(
                ReadRecordsRequest(type, TimeRangeFilter.between(from, to), pageSize = 5000, pageToken = token)
            )
            out += resp.records
            token = resp.pageToken
        } while (token != null)
        return out
    }

    private suspend fun <T : Record> safe(granted: Set<String>, type: KClass<T>, from: Instant, to: Instant): List<T> =
        if (HealthPermission.getReadPermission(type) in granted) runCatching { readAll(type, from, to) }.getOrDefault(emptyList())
        else emptyList()

    suspend fun load(days: Long): RawData {
        val to = Instant.now()
        val from = to.minusSeconds(days * 86400)
        val g = granted()
        val hr = safe(g, HeartRateRecord::class, from, to)
            .flatMap { r -> r.samples.map { Sample(it.time.epochSecond, it.beatsPerMinute.toDouble()) } }
        val hrv = safe(g, HeartRateVariabilityRmssdRecord::class, from, to)
            .map { Sample(it.time.epochSecond, it.heartRateVariabilityMillis) }
        val spo2 = safe(g, OxygenSaturationRecord::class, from, to).map { Sample(it.time.epochSecond, it.percentage.value) }
        val resp = safe(g, RespiratoryRateRecord::class, from, to).map { Sample(it.time.epochSecond, it.rate) }
        val steps = safe(g, StepsRecord::class, from, to).map { Sample(it.startTime.epochSecond, it.count.toDouble()) }
        val kcal = safe(g, ActiveCaloriesBurnedRecord::class, from, to)
            .map { Sample(it.startTime.epochSecond, it.energy.inKilocalories) }
        val sleeps = safe(g, SleepSessionRecord::class, from, to).map { s ->
            SleepSession(s.startTime.epochSecond, s.endTime.epochSecond, s.stages.mapNotNull { st ->
                val stage = when (st.stage) {
                    SleepSessionRecord.STAGE_TYPE_DEEP -> Stage.DEEP
                    SleepSessionRecord.STAGE_TYPE_REM -> Stage.REM
                    SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_SLEEPING -> Stage.LIGHT
                    SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                    SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> Stage.AWAKE
                    else -> null
                }
                stage?.let { StageSpan(st.startTime.epochSecond, st.endTime.epochSecond, it) }
            })
        }
        val workouts = safe(g, ExerciseSessionRecord::class, from, to)
            .map { Workout(it.startTime.epochSecond, it.endTime.epochSecond, it.title ?: exerciseName(it.exerciseType)) }
        // Resting HR records are folded into the HR stream; the engine derives RHR from sleep anyway.
        return RawData(
            heartRate = hr.sortedBy { it.t }, hrv = hrv.sortedBy { it.t }, spo2 = spo2.sortedBy { it.t },
            resp = resp.sortedBy { it.t }, steps = steps.sortedBy { it.t }, activeKcal = kcal.sortedBy { it.t },
            sleeps = sleeps.sortedBy { it.start }, workouts = workouts,
        )
    }

    private fun exerciseName(type: Int) = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walk"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "Run"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "Ride"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "Strength"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
        else -> "Workout"
    }
}
