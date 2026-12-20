package dev.stride.hud

import android.util.Log
import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Carries treadmill telemetry to Home Assistant over MQTT, and coaching back.
 *
 * Uses HA's MQTT discovery so entities create themselves — no YAML to maintain.
 * All telemetry rides one retained JSON state topic; each discovery config picks
 * its field out with a value_template. That keeps publishes to one per poll
 * rather than one per metric.
 *
 * The return path exists because the console cannot reach a language model
 * itself: the WAN block is on, and its clock reads 2022 so TLS would fail even
 * if it were lifted. HA does the thinking and the speaking; this brings back the
 * words.
 */
class MqttPublisher(
    private var broker: String = "",
    private var user: String = "",
    private var pass: String = "",
    private var prefix: String = "stride",
) {

    /**
     * Topics, built from a configurable prefix rather than compiled in.
     *
     * These were `const val`s reading "stride/...". A prefix is the one piece
     * of the topic tree that belongs to whoever owns the broker: `stride/` may
     * already mean something else on somebody's, and two treadmills in one
     * house need to not be the same device. Everything under the prefix is
     * ours and stays fixed.
     */
    val stateTopic get() = "$prefix/treadmill/state"
    val availTopic get() = "$prefix/treadmill/availability"

    /** A coaching moment, on its way to HA to be turned into words. */
    val eventTopic get() = "$prefix/treadmill/event"

    /**
     * The belt is turning and no workout is running.
     *
     * Retained, and deliberately the one topic that survives everything: on
     * 2026-08-28 the belt was found running and the question "what time did it
     * start" had no answer anywhere. The console's logcat holds about a day and
     * had already rolled past it, and nothing else on the machine keeps a
     * record — a runaway is precisely the event during which the console is
     * *not* recording a session, so every ordinary figure it publishes reads
     * zero.
     *
     * Home Assistant's recorder timestamps the ON transition, which is the
     * missing answer. See BeltGuard.enforceStopped.
     */
    val runawayTopic get() = "$prefix/treadmill/runaway"

    /** Per-person workout records live under here, one device each. */
    val personTopic get() = "$prefix/person"

    /** The words coming back. Not retained — a line from last week's walk
     *  reappearing at the start of the next one would be worse than silence. */
    val coachTopic get() = "$prefix/coach/live"

    /**
     * Which of the console's interfaces to show. Publish a UI name here and
     * the console switches to it, so a walk can be set up from a phone before
     * anyone is standing on the belt.
     *
     * Retained state on the sibling topic, so an HA `select` can show which
     * one is up rather than guessing.
     */
    /** Home Assistant's person registry, published by ha/stride_persons.py. */
    val personsTopic get() = "$prefix/persons"

    val uiTopic get() = "$prefix/ui/set"
    val uiStateTopic get() = "$prefix/ui/state"

    /**
     * Routes converted from real outdoor walks, published by the iOS app via
     * `homeassistant/stride_health_webhook.py`. Retained, so a console that
     * boots with a network gets them from the broker whether or not Home
     * Assistant is up — and cached to disk by [Routes] for when it boots with
     * neither.
     *
     * Not under `treadmill/`: a route belongs to the household, not to this
     * machine, and a second treadmill on the same broker should see the same
     * ones.
     */
    val routesTopic get() = "$prefix/routes"

    /**
     * Apply settings changed on the console, without a restart.
     *
     * Tears the connection down first: Paho holds the broker URI for the life
     * of the client, so "reconnecting to a different broker" is a new client,
     * not a reconnect.
     */
    fun reconfigure(broker: String, user: String, pass: String, prefix: String) {
        close()
        this.broker = broker
        this.user = user
        this.pass = pass
        this.prefix = prefix
    }
    companion object {
        const val TAG = FitProConnection.TAG

        const val CLIENT_ID = "stride-treadmill"
        const val DEVICE_ID = "stride_treadmill"
        private const val MAX_PENDING_PUBLISHES = 32

        /** field key -> (display name, unit, device_class or null, icon or null) */
        private val SENSORS = listOf(
            // **Not** prefixed "Treadmill". Home Assistant builds an entity_id
            // from the device name plus the entity name, and this device is
            // called "Treadmill" — so "Treadmill Speed" produced
            // `sensor.treadmill_treadmill_speed`, the word twice, in every
            // entity, forever. Exactly the fault that was found and fixed on
            // the per-person device; this one had been sitting next to it the
            // whole time.
            Sensor("speed", "Speed", "km/h", "speed", null),
            // The setpoint above is what the belt was *told*; these two are what
            // it did. Published since 8 September 2026: a slip reported that
            // morning had to be reconstructed by differencing the whole-metre
            // distance sensor, because the console was already computing this
            // number every poll and then dropping it on the floor.
            Sensor("beltKph", "Belt Speed", "km/h", "speed", null),
            // Raw board RPM. May be a flat zero — see Snapshot.rpm. Recorded so
            // that one walk answers the question either way.
            Sensor("rpm", "Belt RPM", null, null, "mdi:rotate-right"),
            Sensor("incline", "Incline", "%", null, "mdi:angle-acute"),
            Sensor("distance", "Distance", "m", "distance", null),
            Sensor("elapsed", "Elapsed", "s", "duration", null),
            Sensor("pulse", "Pulse", "bpm", null, "mdi:heart-pulse"),
            // The session's own figures, so the post-workout coach can talk
            // about the walk that just happened rather than only about the
            // outdoor walks Apple Health knows the heart rate for.
            Sensor("avgPulse", "Pulse Average", "bpm", null, "mdi:heart-pulse"),
            Sensor("maxPulse", "Pulse Max", "bpm", null, "mdi:heart-pulse"),
            Sensor("calories", "Calories", "kcal", null, "mdi:fire"),
            Sensor("mode", "Mode", null, null, "mdi:state-machine"),
            Sensor("workout", "Workout", null, null, "mdi:shoe-sneaker"),
        )
    }

    data class Sensor(
        val key: String,
        val name: String,
        val unit: String?,
        val deviceClass: String?,
        val icon: String?,
    )

    /**
     * A sensor whose value is not simply `value_json.<key>` — used by the run
     * metrics added 4 Dec 2026. [template] is Jinja and must not contain a
     * double quote (it is dropped into JSON by hand). Null [stateClass] keeps
     * it out of long-term statistics, for text such as who is walking.
     */
    data class Metric(
        val key: String,
        val name: String,
        val template: String,
        val unit: String?,
        val deviceClass: String?,
        val icon: String?,
        val stateClass: String? = "measurement",
    )

    /**
     * The units Home Assistant was last told for pace. Pace is the one figure
     * with no unit HA can convert — min/mi and min/km are just numbers to it —
     * so the sensor is announced in the console's own unit and re-announced if
     * that setting changes. See [publishState].
     */
    @Volatile private var announcedUnits = ""

    /**
     * Run metrics that were already on the state topic but never became
     * entities, so the recorder kept none of them. Added 4 Dec 2026 at the
     * owner's request: "all running metrics for the run worth maintaining".
     * Zero-means-absent figures (pace standing still, a prediction with no
     * model) render as `none` so the history shows a gap rather than a dive.
     */
    private fun runMetrics(units: String): List<Metric> {
        val mi = units == "mi"
        return listOf(
            Metric("pace", "Pace",
                "{{ value_json.pace if value_json.pace > 0 else none }}",
                if (mi) "min/mi" else "min/km", null, "mdi:timer-outline"),
            Metric("avgSpeed", "Average Speed", "{{ value_json.avgSpeed }}",
                "km/h", "speed", null),
            Metric("maxSpeed", "Max Speed", "{{ value_json.maxSpeed }}",
                "km/h", "speed", null),
            Metric("targetSpeed", "Target Speed", "{{ value_json.targetSpeed }}",
                "km/h", "speed", null),
            Metric("avgIncline", "Average Incline", "{{ value_json.avgIncline }}",
                "%", null, "mdi:angle-acute"),
            Metric("maxIncline", "Max Incline", "{{ value_json.maxIncline }}",
                "%", null, "mdi:angle-acute"),
            Metric("targetIncline", "Target Incline", "{{ value_json.targetIncline }}",
                "%", null, "mdi:angle-acute"),
            // Feet, as the owner asked, whatever the console's units.
            Metric("climb", "Climb",
                "{{ ((value_json.climbM | float(0)) * 3.28084) | round(0) }}",
                "ft", "distance", "mdi:elevation-rise"),
            Metric("zone", "Heart Rate Zone",
                "{{ value_json.zone if value_json.zone > 0 else none }}",
                null, null, "mdi:heart-cog"),
            Metric("zoneTarget", "Target Zone",
                "{{ value_json.zoneTarget if value_json.zoneTarget > 0 else none }}",
                null, null, "mdi:target"),
            Metric("hrPredicted", "Predicted Pulse",
                "{{ value_json.hrPredicted if value_json.hrPredicted > 0 else none }}",
                "bpm", null, "mdi:heart-flash"),
            Metric("who", "Walker", "{{ value_json.who }}",
                null, null, "mdi:account", stateClass = null),
        )
    }

    private fun metricConfig(m: Metric, stateTopic: String, uniquePrefix: String,
                             device: String, withAvailability: Boolean): String {
        val parts = ArrayList<String>()
        parts += "\"name\":\"${m.name}\""
        parts += "\"unique_id\":\"${uniquePrefix}_${m.key}\""
        parts += "\"state_topic\":\"$stateTopic\""
        if (withAvailability) parts += "\"availability_topic\":\"$availTopic\""
        parts += "\"value_template\":\"${m.template}\""
        m.unit?.let { parts += "\"unit_of_measurement\":\"$it\"" }
        m.deviceClass?.let { parts += "\"device_class\":\"$it\"" }
        m.icon?.let { parts += "\"icon\":\"$it\"" }
        m.stateClass?.let { parts += "\"state_class\":\"$it\"" }
        parts += device
        return "{${parts.joinToString(",")}}"
    }

    private val treadmillDevice = """
        "device":{"identifiers":["$DEVICE_ID"],"name":"Treadmill",
        "manufacturer":"NordicTrack","model":"C1750","sw_version":"STRIDE"}
    """.trimIndent().replace("\n", "")

    private fun publishRunMetricDiscovery(units: String) {
        announcedUnits = units
        for (m in runMetrics(units)) {
            publishRaw("homeassistant/sensor/$DEVICE_ID/${m.key}/config",
                metricConfig(m, stateTopic, DEVICE_ID, treadmillDevice, true),
                retained = true)
        }
        val auto = ArrayList<String>()
        auto += "\"name\":\"Zone Control\""
        auto += "\"unique_id\":\"${DEVICE_ID}_zoneAuto\""
        auto += "\"state_topic\":\"$stateTopic\""
        auto += "\"availability_topic\":\"$availTopic\""
        auto += "\"value_template\":\"{{ 'ON' if value_json.zoneAuto else 'OFF' }}\""
        auto += "\"payload_on\":\"ON\""
        auto += "\"payload_off\":\"OFF\""
        auto += "\"icon\":\"mdi:heart-settings\""
        auto += treadmillDevice
        publishRaw("homeassistant/binary_sensor/$DEVICE_ID/zoneAuto/config",
                   "{${auto.joinToString(",")}}", retained = true)
        Log.i(TAG, "mqtt discovery published for run metrics (pace in min/$units)")
    }

    private var client: MqttAsyncClient? = null
    private val pendingPublishes = AtomicInteger()
    private val publishBacklogLogged = AtomicBoolean(false)
    @Volatile var connected = false
        private set

    /** topic -> what to do with a payload that arrives on it. */
    private val handlers = LinkedHashMap<String, (String) -> Unit>()

    /**
     * Register interest in a topic. Call before [connect]; the subscription is
     * re-established on every reconnect, since a clean session forgets them.
     */
    fun onMessage(topic: String, handler: (String) -> Unit) {
        handlers[topic] = handler
    }

    /** Connect and publish discovery. Safe to call repeatedly. */
    fun connect(): String? {
        // An attempt that threw leaves its client assigned — see below, where
        // the client is deliberately stored before connecting. Building another
        // on top of it strands the first, and the retry loop that exists for a
        // broker which is not up yet does exactly this every few seconds until
        // it is. Closing a client that never connected is a no-op.
        try { client?.close() } catch (_: Exception) { }
        client = null
        return try {
            val c = MqttAsyncClient(broker, CLIENT_ID, MemoryPersistence())
            c.setCallback(object : MqttCallbackExtended {
                // Fires on the first connect and on every automatic reconnect,
                // which is the only place a clean session's subscriptions can
                // be put back.
                override fun connectComplete(reconnect: Boolean, serverURI: String) {
                    connected = true
                    subscribeAll()
                    if (reconnect) {
                        publishRaw(availTopic, "online", retained = true)
                        Log.i(TAG, "mqtt reconnected")
                    }
                }

                override fun connectionLost(cause: Throwable?) {
                    connected = false
                    Log.w(TAG, "mqtt connection lost: ${cause?.message}")
                }

                override fun messageArrived(topic: String, message: MqttMessage) {
                    val payload = String(message.payload)
                    // A handler throwing here would kill the MQTT thread and
                    // take telemetry down with it — coaching is never worth that.
                    try {
                        handlers[topic]?.invoke(payload)
                    } catch (e: Exception) {
                        Log.w(TAG, "mqtt handler for $topic failed: ${e.message}")
                    }
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) {}
            })

            val opts = MqttConnectOptions().apply {
                userName = user
                password = pass.toCharArray()
                isCleanSession = true
                isAutomaticReconnect = true
                connectionTimeout = 5
                keepAliveInterval = 30
                // Tell HA we're gone if the app dies or the console sleeps.
                setWill(availTopic, "offline".toByteArray(), 1, true)
            }
            // Assigned before connecting: connectComplete fires from inside
            // connect() and needs the client to subscribe with.
            client = c
            c.connect(opts).waitForCompletion()
            connected = true
            // **No subscribeAll() here.** connectComplete above has already run
            // — that is what the comment two lines up is saying — so doing it
            // again subscribed to every topic twice on every start-up. The
            // broker collapses the duplicate subscription, but it redelivers
            // each retained message once per subscribe, so the console handled
            // the persons list and the whole route set twice every boot. One
            // owner of subscriptions, and it is the callback, because it is the
            // only one of the two that also runs on an automatic reconnect.
            publishDiscovery()
            publishRaw(availTopic, "online", retained = true)
            Log.i(TAG, "mqtt connected to $broker")
            null
        } catch (e: Exception) {
            connected = false
            Log.w(TAG, "mqtt connect failed: ${e.message}")
            e.message ?: "unknown error"
        }
    }

    private fun subscribeAll() {
        for (topic in handlers.keys) {
            try {
                client?.subscribe(topic, 0)
                Log.i(TAG, "mqtt subscribed to $topic")
            } catch (e: Exception) {
                Log.w(TAG, "mqtt subscribe to $topic failed: ${e.message}")
            }
        }
    }

    /** One retained discovery config per sensor, all under a single HA device. */
    private fun publishDiscovery() {
        val device = """
            "device":{"identifiers":["$DEVICE_ID"],"name":"Treadmill",
            "manufacturer":"NordicTrack","model":"C1750","sw_version":"STRIDE"}
        """.trimIndent().replace("\n", "")

        for (s in SENSORS) {
            val parts = ArrayList<String>()
            parts += "\"name\":\"${s.name}\""
            parts += "\"unique_id\":\"${DEVICE_ID}_${s.key}\""
            parts += "\"state_topic\":\"$stateTopic\""
            parts += "\"availability_topic\":\"$availTopic\""
            parts += "\"value_template\":\"{{ value_json.${s.key} }}\""
            s.unit?.let { parts += "\"unit_of_measurement\":\"$it\"" }
            s.deviceClass?.let { parts += "\"device_class\":\"$it\"" }
            s.icon?.let { parts += "\"icon\":\"$it\"" }
            // Speed/incline are instantaneous; totals shouldn't be state_class total
            // because the board resets them per workout.
            // Distance and calories climb through a session and reset to zero at
            // the next — that is total_increasing, and it is what lets HA sum
            // them into daily/weekly/monthly totals.
            when (s.key) {
                "distance", "calories" -> parts += "\"state_class\":\"total_increasing\""
                "mode", "workout" -> {}
                else -> parts += "\"state_class\":\"measurement\""
            }
            parts += device

            val topic = "homeassistant/sensor/$DEVICE_ID/${s.key}/config"
            publishRaw(topic, "{${parts.joinToString(",")}}", retained = true)
        }
        // The runaway alarm, as a binary_sensor so HA gives it a proper
        // on/off history rather than a string that has to be parsed back.
        // json_attributes_topic carries how fast and since when, so the
        // recorder keeps the detail alongside the transition.
        val alarm = ArrayList<String>()
        alarm += "\"name\":\"Belt Running Unattended\""
        alarm += "\"unique_id\":\"${DEVICE_ID}_runaway\""
        alarm += "\"state_topic\":\"$runawayTopic\""
        alarm += "\"availability_topic\":\"$availTopic\""
        alarm += "\"value_template\":\"{{ value_json.state }}\""
        alarm += "\"json_attributes_topic\":\"$runawayTopic\""
        alarm += "\"payload_on\":\"ON\""
        alarm += "\"payload_off\":\"OFF\""
        alarm += "\"device_class\":\"problem\""
        alarm += device
        publishRaw("homeassistant/binary_sensor/$DEVICE_ID/runaway/config",
                   "{${alarm.joinToString(",")}}", retained = true)

        // Give it a baseline, or the entity sits at "unknown" until the first
        // runaway and there is nothing to see that it is working.
        //
        // Safe to publish OFF over a retained ON left by a runaway still in
        // progress: enforceStopped re-raises it within a poll or two of the app
        // coming up, because it re-derives the alarm from the belt rather than
        // remembering it. A stale ON that nothing re-raises would be the worse
        // failure — it would mean the belt had stopped and the alarm had not.
        publishRaw(runawayTopic,
                   "{\"state\":\"OFF\",\"kph\":0.0,\"started_at\":\"\",\"seconds\":0}",
                   retained = true)

        // The belt failing to hold its pace. Rides the ordinary state topic
        // rather than a topic of its own — unlike a runaway there is nothing to
        // survive the app dying, because a belt that is short of pace is only
        // short of pace while somebody is walking on it. A binary_sensor rather
        // than a number so the recorder keeps the episode's start and end
        // rather than a line that has to be thresholded back into one.
        val slip = ArrayList<String>()
        slip += "\"name\":\"Belt Short Of Pace\""
        slip += "\"unique_id\":\"${DEVICE_ID}_slipping\""
        slip += "\"state_topic\":\"$stateTopic\""
        slip += "\"availability_topic\":\"$availTopic\""
        slip += "\"value_template\":\"{{ 'ON' if value_json.slipping else 'OFF' }}\""
        slip += "\"payload_on\":\"ON\""
        slip += "\"payload_off\":\"OFF\""
        slip += "\"device_class\":\"problem\""
        slip += device
        publishRaw("homeassistant/binary_sensor/$DEVICE_ID/slipping/config",
                   "{${slip.joinToString(",")}}", retained = true)

        Log.i(TAG, "mqtt discovery published for ${SENSORS.size} sensors " +
                   "+ runaway and slip alarms")
        publishRunMetricDiscovery(announcedUnits.ifEmpty { "km" })
    }

    /**
     * Raise or clear the unattended-belt alarm.
     *
     * Retained on purpose. A runaway that ends because somebody pulled the
     * safety key still has to be visible afterwards — the person who finds the
     * treadmill running is not holding a phone, and the answer needs to still
     * be there when they come looking.
     */
    fun publishRunaway(on: Boolean, kph: Double, startedAt: String, seconds: Long) {
        if (!connected) return
        val payload = buildString {
            append("{\"state\":\"${if (on) "ON" else "OFF"}\",")
            append("\"kph\":${"%.1f".format(kph)},")
            append("\"started_at\":\"$startedAt\",")
            append("\"seconds\":$seconds}")
        }
        publishRaw(runawayTopic, payload, retained = true)
    }

    /**
     * Publish one telemetry frame — the same snapshot the HUD is showing, so
     * `mode` is our session state rather than the board's. The board never
     * leaves `running`, which had HA convinced the treadmill was in use all day.
     */
    fun publishState(s: Snapshot) {
        if (!connected) return
        val units = if (s.units == "mi") "mi" else "km"
        if (units != announcedUnits) publishRunMetricDiscovery(units)
        publishRaw(stateTopic, s.toJson(), retained = true)
    }

    /** Which interface the console is currently showing. Retained: HA should
     *  know the answer without waiting for the next switch. */
    fun publishUi(name: String) {
        if (!connected) return
        publishRaw(uiStateTopic, name, retained = true)
    }

    /** Entity ids have to be stable and boring, whatever someone is called. */
    private fun slug(name: String) =
        name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')

    /** People whose discovery configs have already gone out this run. */
    private val announced = HashSet<String>()

    /**
     * Record a workout against the person who did it.
     *
     * The live telemetry topic stays what it is — there is one treadmill and it
     * has one speed — but a *workout* belongs to whoever was standing on it. So
     * each person gets their own HA device, and only the person currently
     * walking has their state published; everyone else keeps their last value.
     *
     * Distance, time and calories are `total_increasing`: they climb through a
     * session and drop to zero at the start of the next, which is exactly the
     * shape HA needs to sum them into daily, weekly and monthly totals per
     * person.
     *
     * Discovery is published the first time someone actually walks rather than
     * for a fixed list, so the console never invents entities for people who
     * have never used it.
     */
    fun publishPerson(person: Settings.Person, s: Snapshot) {
        if (!connected) return
        val id = person.id
        if (id.isEmpty()) return
        if (announced.add(id)) publishPersonDiscovery(person)

        val payload = buildString {
            append("{")
            append("\"distance\":${"%.0f".format(s.distance)},")
            append("\"elapsed\":${"%.0f".format(s.elapsed)},")
            append("\"calories\":${"%.0f".format(s.calories)},")
            append("\"workout\":\"${s.workout}\",")
            append("\"plan\":\"${if (s.plan.isEmpty()) "casual" else s.plan}\",")
            // Carried in the payload so Home Assistant can join a walk to its
            // person without anyone having to match on a slugged name. Empty
            // for somebody who exists only on the console.
            append("\"ha_person\":\"${person.haPerson}\"")
            append("}")
        }
        publishRaw("$personTopic/$id/state", payload, retained = true)
    }

    private fun publishPersonDiscovery(person: Settings.Person) {
        val who = person.name
        val id = person.id
        val deviceId = "stride_person_$id"
        val device = """
            "device":{"identifiers":["$deviceId"],"name":"STRIDE — $who",
            "manufacturer":"STRIDE","model":"Treadmill workouts"}
        """.trimIndent().replace("\n", "")

        // **Not** prefixed with the person's name. Home Assistant builds an
        // entity_id from the device name and the entity name, so "STRIDE —
        // Sam" plus "Sam Treadmill Distance" produced
        // `sensor.stride_<person>_<person>_treadmill_distance` — the name twice, in
        // every entity, forever. The device already says who this is.
        val sensors = listOf(
            Sensor("distance", "Treadmill Distance", "m", "distance", null),
            Sensor("elapsed", "Treadmill Time", "s", "duration", null),
            Sensor("calories", "Treadmill Calories", "kcal", null, "mdi:fire"),
            Sensor("plan", "Last Workout", null, null, "mdi:map-marker-path"),
        )
        for (sensor in sensors) {
            val parts = ArrayList<String>()
            parts += "\"name\":\"${sensor.name}\""
            parts += "\"unique_id\":\"${deviceId}_${sensor.key}\""
            parts += "\"state_topic\":\"$personTopic/$id/state\""
            parts += "\"value_template\":\"{{ value_json.${sensor.key} }}\""
            sensor.unit?.let { parts += "\"unit_of_measurement\":\"$it\"" }
            sensor.deviceClass?.let { parts += "\"device_class\":\"$it\"" }
            sensor.icon?.let { parts += "\"icon\":\"$it\"" }
            if (sensor.key != "plan") parts += "\"state_class\":\"total_increasing\""
            parts += device
            publishRaw("homeassistant/sensor/$deviceId/${sensor.key}/config",
                       "{${parts.joinToString(",")}}", retained = true)
        }
        publishLastRunDiscovery(person, device, deviceId)
        publishPlanDiscovery(person, device, deviceId)
        Log.i(TAG, "mqtt discovery published for $who")
    }

    /**
     * One record per finished run, cool-down excluded — see RunTotals.
     *
     * Retained, so HA has the latest run after a restart. "Last Run" is a
     * timestamp whose attributes are the whole payload: every run is then a
     * state change in the recorder carrying all of its figures, which is the
     * per-run log Home Assistant never had. The numeric sensors beside it are
     * there for long-term statistics and graphs.
     */
    fun publishLastRun(person: Settings.Person, json: String) {
        if (!connected) return
        val id = person.id
        if (id.isEmpty()) return
        if (announced.add(id)) publishPersonDiscovery(person)
        publishRaw("$personTopic/$id/last_run", json, retained = true)
    }

    /**
     * The run's VO2 max estimate, on a retained topic of its own and only when
     * the run gave one (12 Dec 2026).
     *
     * Not a template on `last_run`, which every run replaces: a short walk
     * gives no estimate, and a sensor reading the 0 it carries would go
     * unknown and break the line. Publishing only real estimates leaves the
     * last one standing, and HA's long-term statistics draw the trend from
     * these with no YAML.
     */
    fun publishVo2(person: Settings.Person, vo2max: Double) {
        if (!connected || vo2max <= 0.0) return
        val id = person.id
        if (id.isEmpty()) return
        if (announced.add(id)) publishPersonDiscovery(person)
        publishRaw("$personTopic/$id/vo2max",
            "{\"vo2max\":${"%.1f".format(java.util.Locale.US, vo2max)}}", retained = true)
    }

    /**
     * The walker's training plan as it stands (PlanTalk.status), retained on
     * `<prefix>/person/<id>/plan`. Returns false when not connected, so the
     * caller knows to send it again rather than think it went.
     */
    fun publishPlan(person: Settings.Person, json: String): Boolean {
        if (!connected) return false
        val id = person.id
        if (id.isEmpty()) return false
        if (announced.add(id)) publishPersonDiscovery(person)
        publishRaw("$personTopic/$id/plan", json, retained = true)
        return true
    }

    /**
     * The plan's sensors (spec §10): plan name, week, today's workout, the
     * week's share done, the next key workout, the last test or race, and
     * the easy-run efficiency and its change since the plan began. Figures
     * that do not apply arrive as null and read as unknown, never as 0. The
     * plan sensor carries the whole payload as attributes, dates included,
     * so a card or an automation can say how old the last test is.
     */
    private fun publishPlanDiscovery(person: Settings.Person, device: String, deviceId: String) {
        val topic = "$personTopic/${person.id}/plan"
        fun orNone(k: String) = "{{ value_json.$k if value_json.$k is not none else none }}"
        val name = ArrayList<String>()
        name += "\"name\":\"Training Plan\""
        name += "\"unique_id\":\"${deviceId}_plan_name\""
        name += "\"state_topic\":\"$topic\""
        name += "\"value_template\":\"{{ value_json.plan }}\""
        name += "\"json_attributes_topic\":\"$topic\""
        name += "\"icon\":\"mdi:calendar-check\""
        name += device
        publishRaw("homeassistant/sensor/$deviceId/plan_name/config", "{${name.joinToString(",")}}", retained = true)
        val metrics = listOf(
            Metric("plan_week", "Plan Week", orNone("week"), null, null, "mdi:calendar-week"),
            Metric("plan_today", "Today's Workout", orNone("today"), null, null, "mdi:run-fast", stateClass = null),
            Metric("plan_week_adherence", "Plan Week Done", orNone("week_adherence"), "%", null, "mdi:check-circle-outline"),
            Metric("plan_next_key", "Next Key Workout", orNone("next_key"), null, null, "mdi:calendar-star", stateClass = null),
            Metric("plan_last_benchmark", "Last Test or Race", orNone("last_benchmark"), null, null, "mdi:flag-checkered", stateClass = null),
            Metric("plan_easy_efficiency", "Easy Run Efficiency", orNone("easy_efficiency"), "m/beat", null, "mdi:heart-cog"),
            Metric("plan_easy_efficiency_change", "Easy Run Efficiency Change", orNone("easy_efficiency_change"), "%", null, "mdi:trending-up"),
        )
        for (m in metrics) {
            publishRaw("homeassistant/sensor/$deviceId/${m.key}/config",
                metricConfig(m, topic, deviceId, device, false), retained = true)
        }
    }

    private fun publishLastRunDiscovery(person: Settings.Person, device: String,
                                        deviceId: String) {
        val topic = "$personTopic/${person.id}/last_run"
        val mi = announcedUnits == "mi"
        val stamp = ArrayList<String>()
        stamp += "\"name\":\"Last Run\""
        stamp += "\"unique_id\":\"${deviceId}_last_run\""
        stamp += "\"state_topic\":\"$topic\""
        stamp += "\"value_template\":\"{{ value_json.ended_at }}\""
        stamp += "\"json_attributes_topic\":\"$topic\""
        stamp += "\"device_class\":\"timestamp\""
        stamp += "\"icon\":\"mdi:run\""
        stamp += device
        publishRaw("homeassistant/sensor/$deviceId/last_run/config",
                   "{${stamp.joinToString(",")}}", retained = true)
        val metrics = listOf(
            if (mi) Metric("last_run_distance", "Last Run Distance",
                    "{{ value_json.distance_mi }}", "mi", "distance", null)
            else Metric("last_run_distance", "Last Run Distance",
                    "{{ value_json.distance_km }}", "km", "distance", null),
            Metric("last_run_duration", "Last Run Duration",
                "{{ value_json.elapsed_min }}", "min", "duration", null),
            Metric("last_run_pace", "Last Run Pace",
                if (mi) "{{ value_json.avg_pace_min_mi }}" else "{{ value_json.avg_pace_min_km }}",
                if (mi) "min/mi" else "min/km", null, "mdi:timer-outline"),
            Metric("last_run_speed", "Last Run Average Speed",
                "{{ value_json.avg_speed_kph }}", "km/h", "speed", null),
            Metric("last_run_avg_hr", "Last Run Average Pulse",
                "{{ value_json.avg_hr if value_json.avg_hr > 0 else none }}",
                "bpm", null, "mdi:heart-pulse"),
            Metric("last_run_max_hr", "Last Run Max Pulse",
                "{{ value_json.max_hr if value_json.max_hr > 0 else none }}",
                "bpm", null, "mdi:heart-pulse"),
            Metric("last_run_climb", "Last Run Climb",
                "{{ value_json.climb_ft }}", "ft", "distance", "mdi:elevation-rise"),
            Metric("last_run_calories", "Last Run Calories",
                "{{ value_json.calories }}", "kcal", null, "mdi:fire"),
            Metric("last_run_avg_incline", "Last Run Average Incline",
                "{{ value_json.avg_incline }}", "%", null, "mdi:angle-acute"),
        )
        for (m in metrics) {
            publishRaw("homeassistant/sensor/$deviceId/${m.key}/config",
                metricConfig(m, topic, deviceId, device, false), retained = true)
        }
        // See publishVo2: its own topic, so a run without an estimate leaves
        // the last one standing.
        val vo2 = Metric("vo2max", "VO2 Max", "{{ value_json.vo2max }}",
            "mL/kg/min", null, "mdi:heart-flash")
        publishRaw("homeassistant/sensor/$deviceId/${vo2.key}/config",
            metricConfig(vo2, "$personTopic/${person.id}/vo2max", deviceId, device, false),
            retained = true)
    }

    /**
     * Announce a coaching moment. Not retained: this is a thing that happened at
     * an instant, and HA either hears it now or the moment has passed.
     */
    fun publishEvent(json: String) {
        if (!connected) {
            Log.i(TAG, "coach: mqtt down, event not sent")
            return
        }
        publishRaw(eventTopic, json, retained = false)
    }

    private fun publishRaw(topic: String, payload: String, retained: Boolean = false) {
        if (!connected) return
        val target = client ?: return
        if (pendingPublishes.incrementAndGet() > MAX_PENDING_PUBLISHES) {
            pendingPublishes.decrementAndGet()
            if (publishBacklogLogged.compareAndSet(false, true)) {
                Log.w(TAG, "mqtt publish backlog full; dropping messages")
            }
            return
        }

        fun finished() {
            pendingPublishes.decrementAndGet()
            publishBacklogLogged.set(false)
        }

        try {
            val msg = MqttMessage(payload.toByteArray()).apply {
                qos = 0
                isRetained = retained
            }
            target.publish(topic, msg, null, object : IMqttActionListener {
                override fun onSuccess(asyncActionToken: IMqttToken?) {
                    finished()
                }

                override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                    finished()
                    Log.w(TAG, "mqtt publish failed on $topic: ${exception?.message}")
                }
            })
        } catch (e: Exception) {
            finished()
            Log.w(TAG, "mqtt publish failed on $topic: ${e.message}")
            connected = false
        }
    }

    fun close() {
        val old = client
        try {
            publishRaw(availTopic, "offline", retained = true)
            old?.disconnect(1000)?.waitForCompletion(1500)
        } catch (_: Exception) {
        }
        connected = false
        client = null
        try { old?.close() } catch (_: Exception) { }
    }
}
