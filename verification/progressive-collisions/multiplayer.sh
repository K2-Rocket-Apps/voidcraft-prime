# Sourced by multiplayer-ship-columns-smoke.sh in a disposable world with the standard census.
collision_run() {
    local space="execute in voidcraft:space run" who z id
    local collide="${space} voidcraftdev collide"
    for who in "${name_a}" "${name_b}"; do
        send "gamemode spectator ${who}"
        send "${space} tp ${who} -43 175 325 facing 0 165 340"
    done
    send "${space} forceload add -40 210 40 420"
    sleep 8
    local offset
    for z in 250 330; do
        offset="$(wc -l < "${server_log}")"
        send "${space} voidcraftdev ship spawn endeavour 0 120 ${z}"
        wait_for "${server_log}" "step stands: the Endeavour is yours" 120 "${offset}" || return 1
    done
    for id in 1 2; do
        wait_for "${server_log}" "lifecycle ship ${id} ACTIVE" 90 || return 1
        send "${collide} shields ${id} off"
        send "voidcraftdev helm ${id} idle"
        send "${collide} target ${id} raise 40"
    done
    sleep 12
    mark "INTACT"
    send "${collide} target 2 opposing 15"
    send "${collide} record 200"
    send "${collide} ram 1 2 15"
    wait_for "${server_log}" 'COLLISION-REPORT .* reason=complete' 120 || return 1
    send "voidcraftdev collision stats"
    sleep 35
    mark "DAMAGED"
    stop_client b
    start_client b || return 1
    send "gamemode spectator ${name_b}"
    send "${space} tp ${name_b} -43 175 325 facing 0 165 340"
    sleep 15
    mark "REJOINED"
}
