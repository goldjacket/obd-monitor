package com.obdmonitor

/**
 * Vehicle profiles. A profile adds trouble-code meanings and plain-language advice for that
 * vehicle, and sensible default warning limits. Codes not listed fall back to the generic list.
 */
object Vehicle {
    const val TUNDRA_2010_57 = "tundra2010_57"
    const val GENERIC = "generic"

    @Volatile var current: String = TUNDRA_2010_57

    data class Info(val desc: String, val tip: String? = null)

    fun name(id: String = current) = when (id) {
        TUNDRA_2010_57 -> "2010 Toyota Tundra TRD, 5.7 L V8 (3UR-FE), gasoline, 6-speed automatic"
        else -> "Generic vehicle (standard OBD-II codes only)"
    }

    fun shortName(id: String = current) = when (id) {
        TUNDRA_2010_57 -> "Tundra 5.7"
        else -> "Generic"
    }

    /** Vehicle-specific default for a warning limit, or null to use the general default. */
    fun defaultFor(t: Threshold): Double? = when {
        current == TUNDRA_2010_57 && t == Threshold.RPM_MAX -> 5600.0   // 3UR-FE peak power is at 5600 rpm
        else -> null
    }

    fun lookup(code: String): Info? = if (current == TUNDRA_2010_57) tundra[code] else null

    private const val MAF_TIP = "On the 5.7 this is often a dirty mass air flow sensor or an intake air leak. Cleaning the MAF sensor with MAF cleaner often fixes it."
    private const val SAI_VALVE_TIP = "Very common on the 5.7 Tundra. It often puts the truck in limp mode with low power. Usually the air injection switching valve on that side of the engine. Toyota issued service bulletins for it, so ask the dealer."
    private const val SAI_PUMP_TIP = "Usually the air injection pump in the passenger-side front fender area, often from water getting in. It can put the truck in limp mode."
    private const val MISFIRE_TIP = "Usually a spark plug or ignition coil. If the check engine light is flashing, ease off and get it checked soon. It can damage the catalytic converters."
    private const val COIL_TIP = "The ignition coil on that cylinder is likely bad. Moving it to another cylinder and seeing if the code follows confirms it."
    private const val VVT_TIP = "Check the oil level and condition first. Low or dirty oil affects the variable valve timing. Then the cam timing oil control valve."
    private const val AF_TIP = "This is the upstream air-fuel ratio sensor. It's often set off by an intake leak or a dirty MAF sensor rather than the sensor itself."
    private const val TRANS_TIP = "Check the transmission fluid and avoid towing or hard driving until it's looked at."
    private const val EVAP_TIP = "An emissions vapour leak. Not urgent for driving. Check that the gas cap clicks tight."
    private const val THROTTLE_TIP = "Electronic throttle fault. The truck may go into reduced power mode."

    private val tundra: Map<String, Info> = buildMap {
        // Secondary air injection (well-known on the 3UR-FE)
        put("P0410", Info("Secondary air injection system malfunction", SAI_PUMP_TIP))
        put("P0412", Info("Secondary air injection switching valve A circuit", SAI_VALVE_TIP))
        put("P0418", Info("Secondary air injection relay A circuit", SAI_PUMP_TIP))
        put("P0419", Info("Secondary air injection relay B circuit", SAI_PUMP_TIP))
        put("P2440", Info("Air injection switching valve stuck open, bank 1", SAI_VALVE_TIP))
        put("P2441", Info("Air injection switching valve stuck closed, bank 1", SAI_VALVE_TIP))
        put("P2442", Info("Air injection switching valve stuck open, bank 2", SAI_VALVE_TIP))
        put("P2443", Info("Air injection switching valve stuck closed, bank 2", SAI_VALVE_TIP))
        put("P2444", Info("Air injection pump stuck on, bank 1", SAI_PUMP_TIP))
        put("P2445", Info("Air injection pump stuck off, bank 1", SAI_PUMP_TIP))
        put("P2446", Info("Air injection pump stuck on, bank 2", SAI_PUMP_TIP))
        put("P2447", Info("Air injection pump stuck off, bank 2", SAI_PUMP_TIP))

        // Fuel mixture
        put("P0171", Info("Engine running lean, bank 1", MAF_TIP))
        put("P0174", Info("Engine running lean, bank 2", MAF_TIP))
        put("P0172", Info("Engine running rich, bank 1", "Often a leaking injector, high fuel pressure or a faulty air-fuel sensor."))
        put("P0175", Info("Engine running rich, bank 2", "Often a leaking injector, high fuel pressure or a faulty air-fuel sensor."))
        put("P0101", Info("Mass air flow sensor range or performance", MAF_TIP))
        put("P0102", Info("Mass air flow sensor circuit low", "Check the MAF sensor plug and wiring."))
        put("P0103", Info("Mass air flow sensor circuit high", "Check the MAF sensor plug and wiring."))

        // Misfires and ignition (V8: cylinders 1 to 8)
        put("P0300", Info("Random or multiple cylinder misfire", MISFIRE_TIP))
        for (c in 1..8) put("P030$c", Info("Cylinder $c misfire", MISFIRE_TIP))
        for ((i, l) in "ABCDEFGH".withIndex()) put("P035${i + 1}", Info("Ignition coil ${l}, cylinder ${i + 1}, circuit fault", COIL_TIP))

        // Air-fuel ratio and oxygen sensors
        put("P2195", Info("Air-fuel sensor stuck lean, bank 1 sensor 1", AF_TIP))
        put("P2196", Info("Air-fuel sensor stuck rich, bank 1 sensor 1", AF_TIP))
        put("P2197", Info("Air-fuel sensor stuck lean, bank 2 sensor 1", AF_TIP))
        put("P2198", Info("Air-fuel sensor stuck rich, bank 2 sensor 1", AF_TIP))
        put("P2237", Info("Air-fuel sensor current control circuit, bank 1 sensor 1", "Likely the air-fuel sensor or its wiring."))
        put("P2238", Info("Air-fuel sensor current control circuit low, bank 1 sensor 1", "Likely the air-fuel sensor or its wiring."))
        put("P2239", Info("Air-fuel sensor current control circuit high, bank 1 sensor 1", "Likely the air-fuel sensor or its wiring."))
        put("P2240", Info("Air-fuel sensor current control circuit, bank 2 sensor 1", "Likely the air-fuel sensor or its wiring."))
        put("P2241", Info("Air-fuel sensor current control circuit low, bank 2 sensor 1", "Likely the air-fuel sensor or its wiring."))
        put("P2242", Info("Air-fuel sensor current control circuit high, bank 2 sensor 1", "Likely the air-fuel sensor or its wiring."))
        put("P0031", Info("Air-fuel sensor heater circuit low, bank 1 sensor 1", "Usually the sensor's heater has failed."))
        put("P0032", Info("Air-fuel sensor heater circuit high, bank 1 sensor 1", "Usually the sensor's heater has failed."))
        put("P0051", Info("Air-fuel sensor heater circuit low, bank 2 sensor 1", "Usually the sensor's heater has failed."))
        put("P0052", Info("Air-fuel sensor heater circuit high, bank 2 sensor 1", "Usually the sensor's heater has failed."))
        put("P0136", Info("Rear oxygen sensor circuit, bank 1 sensor 2"))
        put("P0137", Info("Rear oxygen sensor low voltage, bank 1 sensor 2"))
        put("P0138", Info("Rear oxygen sensor high voltage, bank 1 sensor 2"))
        put("P0141", Info("Rear oxygen sensor heater circuit, bank 1 sensor 2"))
        put("P0156", Info("Rear oxygen sensor circuit, bank 2 sensor 2"))
        put("P0157", Info("Rear oxygen sensor low voltage, bank 2 sensor 2"))
        put("P0158", Info("Rear oxygen sensor high voltage, bank 2 sensor 2"))
        put("P0161", Info("Rear oxygen sensor heater circuit, bank 2 sensor 2"))

        // Catalytic converters
        put("P0420", Info("Catalytic converter efficiency low, bank 1", "Check for exhaust leaks and oxygen sensor codes first. Not urgent for driving."))
        put("P0430", Info("Catalytic converter efficiency low, bank 2", "Check for exhaust leaks and oxygen sensor codes first. Not urgent for driving."))

        // Evaporative emissions
        put("P0441", Info("Evaporative system incorrect purge flow", EVAP_TIP))
        put("P0442", Info("Evaporative system small leak", EVAP_TIP))
        put("P0455", Info("Evaporative system large leak", "Most often a loose or worn gas cap. Tighten it until it clicks."))
        put("P0456", Info("Evaporative system very small leak", EVAP_TIP))
        put("P043E", Info("Evaporative leak check reference orifice low flow", "Common on Toyotas. Usually the charcoal canister leak detection pump. Not urgent for driving."))
        put("P043F", Info("Evaporative leak check reference orifice high flow", "Common on Toyotas. Usually the charcoal canister leak detection pump. Not urgent for driving."))
        put("P2401", Info("Evaporative leak detection pump control circuit low", EVAP_TIP))
        put("P2402", Info("Evaporative leak detection pump control circuit high", EVAP_TIP))
        put("P2419", Info("Evaporative system switching valve control circuit low", EVAP_TIP))

        // Variable valve timing (dual VVT-i)
        put("P0011", Info("Intake cam timing over-advanced or performance, bank 1", VVT_TIP))
        put("P0012", Info("Intake cam timing over-retarded, bank 1", VVT_TIP))
        put("P0014", Info("Exhaust cam timing over-advanced or performance, bank 1", VVT_TIP))
        put("P0021", Info("Intake cam timing over-advanced or performance, bank 2", VVT_TIP))
        put("P0022", Info("Intake cam timing over-retarded, bank 2", VVT_TIP))
        put("P0024", Info("Exhaust cam timing over-advanced or performance, bank 2", VVT_TIP))
        put("P0016", Info("Crankshaft and intake camshaft position correlation, bank 1", "Can mean a stretched timing chain or a cam timing problem. Get it checked."))
        put("P0017", Info("Crankshaft and exhaust camshaft position correlation, bank 1", "Can mean a stretched timing chain or a cam timing problem. Get it checked."))
        put("P0018", Info("Crankshaft and intake camshaft position correlation, bank 2", "Can mean a stretched timing chain or a cam timing problem. Get it checked."))
        put("P0019", Info("Crankshaft and exhaust camshaft position correlation, bank 2", "Can mean a stretched timing chain or a cam timing problem. Get it checked."))

        // Sensors
        put("P0115", Info("Coolant temperature sensor circuit"))
        put("P0116", Info("Coolant temperature sensor range or performance"))
        put("P0117", Info("Coolant temperature sensor low input"))
        put("P0118", Info("Coolant temperature sensor high input"))
        put("P0125", Info("Engine takes too long to warm up", "Usually a thermostat stuck open."))
        put("P0128", Info("Coolant below thermostat temperature", "Usually a thermostat stuck open. The heater may blow cooler than normal."))
        put("P0327", Info("Knock sensor 1 circuit low, bank 1", "On the 5.7 the knock sensors sit under the intake manifold, so replacing them is a bigger job."))
        put("P0328", Info("Knock sensor 1 circuit high, bank 1", "On the 5.7 the knock sensors sit under the intake manifold, so replacing them is a bigger job."))
        put("P0332", Info("Knock sensor 2 circuit low, bank 2", "On the 5.7 the knock sensors sit under the intake manifold, so replacing them is a bigger job."))
        put("P0333", Info("Knock sensor 2 circuit high, bank 2", "On the 5.7 the knock sensors sit under the intake manifold, so replacing them is a bigger job."))
        put("P0335", Info("Crankshaft position sensor circuit", "The engine may stall or not start. Get it checked soon."))
        put("P0340", Info("Camshaft position sensor circuit, bank 1"))
        put("P0345", Info("Camshaft position sensor circuit, bank 2"))
        put("P0500", Info("Vehicle speed sensor", "Speedometer and shifting may act up."))

        // Throttle and idle
        put("P0120", Info("Throttle position sensor A circuit", THROTTLE_TIP))
        put("P0121", Info("Throttle position sensor A range or performance", THROTTLE_TIP))
        put("P0122", Info("Throttle position sensor A circuit low", THROTTLE_TIP))
        put("P0123", Info("Throttle position sensor A circuit high", THROTTLE_TIP))
        put("P0222", Info("Throttle position sensor B circuit low", THROTTLE_TIP))
        put("P0223", Info("Throttle position sensor B circuit high", THROTTLE_TIP))
        put("P2111", Info("Throttle stuck open", THROTTLE_TIP))
        put("P2112", Info("Throttle stuck closed", THROTTLE_TIP))
        put("P2118", Info("Throttle motor current range", THROTTLE_TIP))
        put("P2119", Info("Throttle body range or performance", THROTTLE_TIP))
        put("P2135", Info("Throttle position sensors A and B disagree", THROTTLE_TIP))
        put("P0505", Info("Idle control system"))
        put("P0506", Info("Idle speed lower than expected"))
        put("P0507", Info("Idle speed higher than expected", "Often an intake leak or a dirty throttle body."))

        // Electrical and computer
        put("P0560", Info("System voltage", "Check the battery and alternator."))
        put("P0562", Info("System voltage low", "Check the battery, its terminals and the alternator."))
        put("P0563", Info("System voltage high", "The alternator may be overcharging."))
        put("P0604", Info("Engine computer memory error"))
        put("P0606", Info("Engine computer processor fault"))
        put("P0617", Info("Starter relay circuit high"))

        // 6-speed automatic transmission
        put("P0705", Info("Transmission range (gear position) sensor circuit", TRANS_TIP))
        put("P0710", Info("Transmission fluid temperature sensor circuit", TRANS_TIP))
        put("P0711", Info("Transmission fluid temperature sensor range or performance", TRANS_TIP))
        put("P0712", Info("Transmission fluid temperature sensor circuit low", TRANS_TIP))
        put("P0713", Info("Transmission fluid temperature sensor circuit high", TRANS_TIP))
        put("P0715", Info("Transmission input speed sensor", TRANS_TIP))
        put("P0717", Info("Transmission input speed sensor no signal", TRANS_TIP))
        put("P0720", Info("Transmission output speed sensor", TRANS_TIP))
        put("P0741", Info("Torque converter clutch stuck off", TRANS_TIP))
        put("P0746", Info("Transmission pressure control solenoid A performance", TRANS_TIP))
        put("P0750", Info("Shift solenoid A", TRANS_TIP))
        put("P0751", Info("Shift solenoid A performance or stuck off", TRANS_TIP))
        put("P0755", Info("Shift solenoid B", TRANS_TIP))
        put("P0756", Info("Shift solenoid B performance or stuck off", TRANS_TIP))
        put("P0760", Info("Shift solenoid C", TRANS_TIP))
        put("P0761", Info("Shift solenoid C performance or stuck off", TRANS_TIP))
        put("P0765", Info("Shift solenoid D", TRANS_TIP))
        put("P0766", Info("Shift solenoid D performance or stuck off", TRANS_TIP))
        put("P0770", Info("Shift solenoid E", TRANS_TIP))
        put("P0771", Info("Shift solenoid E performance or stuck off", TRANS_TIP))
        put("P0894", Info("Transmission slipping", TRANS_TIP))
        put("P0973", Info("Shift solenoid A control circuit low", TRANS_TIP))
        put("P0974", Info("Shift solenoid A control circuit high", TRANS_TIP))
        put("P2714", Info("Transmission pressure control solenoid D performance or stuck off", TRANS_TIP))
        put("P2716", Info("Transmission pressure control solenoid D electrical", TRANS_TIP))
        put("P2769", Info("Torque converter clutch circuit low", TRANS_TIP))
        put("P2770", Info("Torque converter clutch circuit high", TRANS_TIP))

        // Network
        put("U0001", Info("Vehicle communication network fault", "Check for corroded connectors or recent electrical work."))
        put("U0100", Info("Lost communication with the engine computer", "Check the battery and wiring. Get it checked soon."))
        put("U0101", Info("Lost communication with the transmission computer", TRANS_TIP))
        put("U0121", Info("Lost communication with the ABS computer", "ABS and stability control may be off."))
        put("U0155", Info("Lost communication with the instrument cluster"))

        // Toyota brake/stability codes that link to the engine
        put("C1201", Info("Engine control system fault reported to the stability control", "On Toyotas this lights the VSC and TRAC lights whenever the engine has a fault. Fixing the engine code clears it."))
        put("C1241", Info("Low or unstable battery voltage reported to the brake system", "Check the battery and alternator."))
    }
}
