package dev.voidcraft.bootstrap.computer;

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
                + " every domain. Computer Station: COMMAND and VIEWSCREEN. Every role also works the main viewer."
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
                + " crew member sits down or presses one of its keys. A match ship's computer takes no console."
                + " Anyone can do the same from the Computer Station's panel without Lumen.");
        TOPICS.put("power", "Reactors and generators feed networks of conduit; a powered block is fed only when"
                + " a conduit, generator, reactor, storage or breaker touches one of its faces. When generation"
                + " cannot meet demand, loads are shed by priority band: SHED first, then LOW, NORMAL, HIGH, and"
                + " CRITICAL (life support) last. Engineering can change a load's priority, set a reactor's output"
                + " target, scram, shut down, restart or flush coolant. An open breaker isolates everything behind"
                + " it. A destroyed conduit can split a network so part of the ship has no generation; repair it with"
                + " a Conduit Splicer. The Helm's power pips (engines, shields, weapons) divide twelve pips between"
                + " the three families.");
        TOPICS.put("shields", "Shields have six faces: forward, aft, port, starboard, dorsal, ventral. Each face"
                + " has charge drawn from power; a hit drains the face it lands on and a face at zero collapses and"
                + " lets damage through to the hull until it recharges. A face can be boosted (overcharged to 130%)"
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
        TOPICS.put("viewscreen", "The main viewscreen shows a hull camera: forward, aft, port, starboard, up,"
                + " down or a chase view, can track a target and zoom. Any bridge role can change it.");
    }

    private LumenManual() {
    }

    static List<String> topics() {
        return List.copyOf(TOPICS.keySet());
    }

    static String text(String topic) {
        return TOPICS.getOrDefault(topic, "No such topic.");
    }
}
