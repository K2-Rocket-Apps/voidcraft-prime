package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The crew manual Lumen may quote (ADR-0136 D5): how Voidcraft's systems work in general, written from the ADRs and
 * the player docs. It holds no state of any ship, so quoting it can never disclose anything, and it lets a model
 * propose a fix ("open the breaker", "match their weapon frequency") in the game's own terms instead of guessing.
 */
final class LumenManual {

    private static final Map<String, String> TOPICS = new LinkedHashMap<>();

    static {
        TOPICS.put("stations", "Every console is a station with a role, and a role holds command domains. Helm:"
                + " FLIGHT and NAVIGATION. Tactical: WEAPONS, SHIELDS and TRACTOR. Operations: TRACTOR. Engineering:"
                + " POWER. Science: SENSORS. Damage Control: DAMAGE_CONTROL (and exterior access for airlocks)."
                + " Captain: COMMAND (the whole-ship systems display, and console claims). Conn (single-seat ships):"
                + " every domain. Transporter Operations: TRANSPORTER. Defense: DEFENSE. Automation Console:"
                + " AUTOMATION. Computer Station: COMMAND and VIEWSCREEN. Every role also works the main viewer."
                + " Sitting at a console takes its seat and control lease; an exclusive console (Helm, Tactical,"
                + " Captain, Conn) admits one operator at a time. A command is admitted only for a domain the seat's"
                + " role holds, with a live lease, while the operator is at the console.");
        TOPICS.put("computer", "The ship computer runs only while at least one computer core is intact and served"
                + " power (8 W each). A core can be damaged and keep running; destroyed or unpowered, the computer"
                + " goes silent, every console still works by hand, and every console the computer had taken goes"
                + " back. Each ship has her own computer, with a seat of its own at her Computer Station: it belongs to"
                + " the ship, so what it is doing goes on after the crew member who ordered it walks away. Any of her"
                + " crew aboard can give it orders. To carry one out it works through the speaker's own console when"
                + " that console has the controls, and otherwise takes the controls of any console nobody is sitting"
                + " at, standing the ship's own ENGAGE ALL or kept course down if they hold it. It never takes a"
                + " console a crew member sits at or the Captain has claimed, and gives each one back the moment a"
                + " crew member sits down or presses one of its keys. Lumen is off in Fleet Battle."
                + " Anyone can do the same from the Computer Station's panel without Lumen.");
        TOPICS.put("power", "Reactors and generators feed networks of conduit; a powered block is fed only when"
                + " a conduit, generator, reactor, storage or breaker touches one of its faces. When generation"
                + " cannot meet demand, loads are shed by priority band: SHED first, then LOW, NORMAL, HIGH, and"
                + " CRITICAL (life support) last. Engineering can change a load's priority, set a reactor's output"
                + " target, scram, shut down, restart or flush coolant. An open breaker isolates everything behind"
                + " it. A destroyed conduit can split a network so part of the ship has no generation; repair it with"
                + " a Conduit Splicer. The Helm's power pips (engines, shields, weapons) divide twelve pips between"
                + " the three families. A battery holds five seconds of its reactor class's output, charges at a"
                + " thousandth of its size a tick, and keeps a fifth for life support. Out of the fight, with a"
                + " network's plant dead, or critical and short of air, the life support lock makes that network's"
                + " batteries feed only life support; Engineering or the Captain can order it off until power"
                + " returns (breaker_order life_support_lock_off).");
        TOPICS.put("environment", "Stars heat and irradiate ships in space. Sunlight falls off with the inverse"
                + " square: Earth orbit is warm and harmless, Mercury orbit warns, closer in damages. Raised,"
                + " powered shields block most of the heat and much of the radiation and cost watts; more raised"
                + " faces block more. Past the warning line the hull loses sensors, computers and life support"
                + " first; a strong or continuing dose hurts the crew, who heal away from the source. Sheltered"
                + " zones such as the Cradle Field and match arenas cap sunlight at Earth level. Solar flares are"
                + " warned before they peak; radiation belts circle some planets; a planet's shadow blocks its star."
                + " On a world the air sets the hull's temperature and fast flight in it heats the hull. Rooms warm"
                + " through their walls and doors, and spare reactor cooling keeps them below the hull. A hull past"
                + " the warning line also loads the reactors. Engineering, the Captain's display, Science with a"
                + " working sensor array and ship_system_status environment show the same numbers; the HULL HEAT,"
                + " RADIATION and SOLAR FLARE warnings can trigger automation rules.");
        TOPICS.put("shields", "Shields have six faces: forward, aft, port, starboard, dorsal, ventral. Each face"
                + " has charge drawn from power; a hit drains the face it lands on and a face at zero collapses and"
                + " lets damage through to the hull until it recharges. A torpedo or missile goes off on a face that"
                + " is up; if it breaks that face, what it has left strikes the hull where its path meets it. If the"
                + " face holds, nothing goes through to the hull behind it, but a round whose frequency is close to"
                + " the shield's still slips part of its power past the face: that part goes off at the bubble and"
                + " can still open outer armour within its blast."
                + " A face can be boosted (overcharged to 130%)"
                + " at a cost in power and heat. Shield frequency matters: matching an attacker's weapon frequency"
                + " blunts its fire. Shields can be raised or lowered from Tactical, and Engineering sets each face's"
                + " power priority.");
        TOPICS.put("weapons", "A mount fires only when it is powered, charged, cool, off cooldown, within its arc"
                + " and not blocked by its own hull; launchers also need ammunition in their magazine. Tactical fires"
                + " by bank or family (phasers, beams, spinal, torpedoes) or one mount at a time, aimed at the seat's"
                + " own designation or along each mount's boresight. Torpedoes need a designation and are guided by"
                + " the lock. Each press is answered on the fire-result channel: hit shield, hit hull, miss, or"
                + " refused with its reason. Point defense on AUTO engages incoming torpedoes.");
        TOPICS.put("targeting", "Contacts come only from the ship's own sensors, and each station has its own"
                + " picture: a contact is named by a token that means something only at that station. Designating a"
                + " contact starts a lock; the lock's quality depends on sensor tier, range and jamming. A contact"
                + " the sensors do not hold cannot be designated, and the ship will say only that the target is"
                + " unavailable.");
        TOPICS.put("tractor", "Tractor emitters (T1, T2, ...) hold, pull (reel in to a 12 m standoff), push, tow"
                + " (hold at the tow length) or dock a hull. A designated beam needs a guiding lock on the seat's"
                + " tractor designation; a boresight beam takes the first hull along the emitter's axis. Light,"
                + " standard and capital emitters reach 64, 96 and 160 m within a 45 degree cone; a held beam breaks"
                + " past 1.1 times its range, when the target leaves 60 degrees, on lost power, overheating, or a"
                + " shield in the way. Strength and tow length are set per emitter.");
        TOPICS.put("autopilot", "The Helm's autopilot can hold station, cruise ahead, go to world coordinates,"
                + " approach the Helm's selected contact to a standoff (measured hull to hull, 10 to 2000 m, default"
                + " 60), follow it at that standoff, or orbit it. It flies with the ship's real engines and reports"
                + " en route, arrived, tracking, target lost or no thrust. Any manual Helm key, ALL STOP or E-STOP"
                + " releases it. A course set at the Helm keeps flying when its pilot leaves.");
        TOPICS.put("engage_all", "Tactical's ENGAGE ALL hands the Helm and Tactical to the ship's engagement"
                + " automation, which designates, locks, fires and manoeuvres against every contact its rules allow"
                + " (weapons free, hostile only, or pursue one designation) until none is left, then holds station."
                + " It needs both a Helm and a Tactical console free of crew, and any crew control at either takes"
                + " them back and stands it down.");
        TOPICS.put("sensors", "Sensor arrays run passive (quiet, shorter range), active (full) or focused (long,"
                + " narrow and loud). Scans progress from basic detection to better classification to deep analysis"
                + " (subsystems, shield frequency). An unpowered array is blind. Jamming degrades contacts and"
                + " locks; decoys appear as contacts until scanned.");
        TOPICS.put("damage_control", "Damage destroys blocks and components physically. Damage Control lists"
                + " repair tasks with the tool each needs, hull breaches, bulkheads, and equipment that is intact but"
                + " unpowered. Repairs are done by hand with the right tool. A breached room vents to space; doors"
                + " and blast doors can seal it, and an automatic bulkhead closes itself when it has power.");
        TOPICS.put("airlocks", "An airlock cycles between the interior and exterior; its pump needs power and the"
                + " room beside it needs air to spare. Doors refuse to open against a large pressure difference."
                + " Cycling from a station needs a role with exterior access (Damage Control or the Conn).");
        TOPICS.put("claims", "Seated in the Captain's chair or at the Captain's console, the Captain may claim one"
                + " console's controls (Helm, Tactical, Engineering, Science, Operations, Damage Control) and hand"
                + " them back. While claimed, that console's own operator is refused by name. Claims end when the"
                + " Captain's lease ends. The Computer Station's claims are different: it may claim only a console"
                + " nobody sits at, and gives it back to the first crew member who takes it; the Captain's claim also"
                + " takes a console from the Computer Station, never the other way round. On a match ship neither may"
                + " claim.");
        TOPICS.put("navigation", "The Helm's star map plans routes only from the ship's own charts, from galaxy"
                + " to system to body to surface; what she has not charted she cannot route to. A destination has a"
                + " fastest and a safest route, each a list of legs, some needing warp. Confirming a route makes it"
                + " the ship's one confirmed route; the server plans it again when it is confirmed, so a route the"
                + " charts no longer support is refused or marked stale. The autopilot and the warp drive fly the"
                + " confirmed route's legs. A second galaxy, Andromeda, is reached by one lane, from Vael to Ilith,"
                + " that only Transwarp flies: a ship without a working Transwarp core is told there is no route"
                + " for that reason. Surveying Vael charts that lane and Ilith; the rest of Andromeda is charted by"
                + " going there. With both galaxies charted the star map has a level above them, Known Space.");
        TOPICS.put("warp", "The warp drive flies a confirmed route's warp leg. The Helm arms it (the drive checks"
                + " her systems and charges the field), Engineering confirms it (on a ship with nobody at Engineering"
                + " or in the Captain's chair the Helm may confirm), and once the field is full the Helm engages. Abort"
                + " drops out at once from any station; a ship that dropped out can resume down the lane or return"
                + " along it. Coils heat in transit and the drive cools down after. Hazards along a lane can drop her"
                + " out early. Every refusal names the one thing that is wrong. In an emergency the Captain (or the"
                + " Helm, on a ship with nobody in the Captain's chair) may authorise an EMERGENCY WARP on the"
                + " confirmed route: for that one warp it overrides Engineering's confirmation, critical condition, a"
                + " mission kill, damaged coils and reactor heat warnings, and keeps a field already charging. It never"
                + " overrides anything physical: it needs at least one working coil, a producing reactor, navigation, a"
                + " usable route and destination, open space clear of gravity wells and blockers, and a full field;"
                + " only the working coils charge and carry her. She is as vulnerable as ever while it charges and"
                + " spins up, and it fails, as any warp does, when power, coils or the destination are lost. A lane"
                + " only Transwarp flies, such as Vael to Ilith, is refused to any other drive, emergency or not; a"
                + " Transwarp core lost on it drops her out, and once it is repaired she resumes or returns.");
        TOPICS.put("warp_scanner", "A warp scanner reads other ships' forming warp fields (charging, ready or"
                + " spinning up) out to " + scannerRange(ComponentGrade.LIGHT) + " light, "
                + scannerRange(ComponentGrade.STANDARD) + " standard, " + scannerRange(ComponentGrade.CAPITAL)
                + " capital, " + scannerRange(ComponentGrade.SUPERCAPITAL) + " supercapital and "
                + scannerRange(ComponentGrade.STRATEGIC) + " strategic; a Riptide field is read at half range. A"
                + " larger class reads more: light only that a field forms, standard its band and how full it is and"
                + " whether she is spinning up, capital her coils, her lane and her drive, supercapital the wake a"
                + " ship leaves where she went to warp or came out, strategic her exact time to arrival. It reads"
                + " nothing when destroyed, damaged, unpowered, or drowned by her own hot coils,"
                + " and never a ship whose stealth hides her from this crew. From a field whose lane it reads, the"
                + " Helm may order INTERCEPT: the drive arms for the end of her lane on the fastest route charted"
                + " there, and the answer says when each ship would arrive going now at full power. A route of more"
                + " than one warp has stops on the way, where she drops out and her crew slow her and arm again:"
                + " then her time is only the soonest she could arrive, and no lead over the other ship is sure.");
        TOPICS.put("slipstream", "SLIPSTREAM chases a ship in warp into her own bubble. The Helm names a field"
                + " or a departed wake the ship's warp scanner reads, and a side: behind, above or below. Only a"
                + " ship whose lane is read may be chased, so it takes a capital warp scanner or better; a drive at"
                + " rest is armed for her lane first. Once both ships are in her lane the catch is reckoned every"
                + " second from where each really is: a Warp drive chases one factor higher than it flies (never"
                + " past 9), Transwarp and Riptide at their own. She must be slower than you, you must be behind"
                + " her, and you must reach her before she reaches the end of her lane. Once level you hold station"
                + " beside her at her speed: you never pass her and never arrive before her. Her wall tears at least "
                + dev.voidcraft.domain.warp.SlipstreamSolve.JOIN_MIN_TICKS / 20 + " seconds before she arrives;"
                + " when her lane is too short for that, her arrival waits for the break-in."
                + " Chasers that would catch her within 10 seconds of one another break in together; both crews are"
                + " told 5 seconds before her wall tears, and both ships go to red alert. One bubble holds at most"
                + " the server's limit of ships, 6 by default. Inside, you ride with her and come out at the end of"
                + " her lane beside her, or where she drops out. Cancel the chase before the break-in; once in, you"
                + " leave by aborting the warp. ship_system_status chase shows each ship in warp read and the"
                + " catch.");
        TOPICS.put("planets", "A ship in space can ask to enter a bound planet's orbit: the Helm's INTERCEPT"
                + " autopilot flies her with her own engines onto the planet's predicted track, and she is captured"
                + " into upper orbit only when its capture line physically reaches her, arriving where she crossed"
                + " with her own velocity. A hull whose thrusters cannot fly the interception is refused. The pilot"
                + " may take the stick at any time; pressing enter orbit again hands it back. From upper orbit she"
                + " can ask to leave and is returned to space. Only hulls within the"
                + " crossing limit may cross, a transfer is queued and staged, and her crew alone are told its"
                + " progress. Cancel withdraws a request that has not yet moved her.");
        TOPICS.put("defense", "Hull field emitters polarize the hull: a polarized section turns part of each hit,"
                + " more at a higher power level (1 to 4), at a power cost. Breach fields are emergency patches the"
                + " emitters project over holes. Cloaking devices give camouflage or a cloak. Camouflage drops the"
                + " shields, halves polarization and makes her hard to see and lock; she can still fire, but each"
                + " shot gives her away for a moment. The cloak drops the shields, takes polarization off and locks"
                + " every weapon; nobody outside her can see her and sensors struggle to find her, more so the slower"
                + " she goes. Flying hard past the devices' rating makes the field unstable and then breaks it, and"
                + " ordering shields up decloaks her first. A Fleet Battle forbids both. The Defense console sets all"
                + " of it and the ship's transport inhibitors.");
        TOPICS.put("transporter", "A transporter moves people standing on a pad to another pad, a ship, a landing"
                + " site, a station or a beacon. Choose the destination, lock (range and interference make a lock"
                + " slower and weaker), then energize once the lock is stable and the capacitor full. A raised shield"
                + " face blocks transport through it unless a transport window is opened on that face; a friendly"
                + " ship may approve windows by herself. Crew can be recalled by communicator, asked first unless they"
                + " agreed in advance. Inhibitors, scramblers and hostile shields stop a transport. Involuntary"
                + " transport needs the Captain's authorization and the server's consent setting, and the ship's"
                + " computer never starts one.");
        TOPICS.put("drones", "Repair drones live in drone bays. With automatic dispatch on they launch to open"
                + " repair tasks by priority, carry material from the bay locker, and come home before their battery"
                + " runs too low; a drone can also be launched, recalled, paused, resumed or serviced by hand from"
                + " the Damage Control console's Drones tab. A destroyed drone is fabricated again in its bay from"
                + " material.");
        TOPICS.put("automation", "The Automation Console shows every automation aboard and switches three of them:"
                + " return fire, the course keeper (which flies a course on after its pilot leaves) and the crew's"
                + " own rules. A rule is WHEN something happens, IF a condition holds, THEN press an existing"
                + " console command; it acts from a server seat at the ship's own console and gives way to every crew"
                + " member and other automation. Return fire and custom rules are off in a Fleet Battle.");
        TOPICS.put("viewscreen", "The main viewscreen shows a hull camera: forward, aft, port, starboard, up,"
                + " down or a chase view, can track a target and zoom. Any bridge role can change it.");
    }

    private LumenManual() {
    }

    private static String scannerRange(ComponentGrade grade) {
        return dev.voidcraft.model.warp.WarpScannerClasses.rangeMetres(grade) / 1000 + " km";
    }

    static List<String> topics() {
        return List.copyOf(TOPICS.keySet());
    }

    static String text(String topic) {
        return TOPICS.getOrDefault(topic, "No such topic.");
    }
}
