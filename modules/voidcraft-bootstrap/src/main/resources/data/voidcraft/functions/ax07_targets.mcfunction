kill @e[tag=ax07_dummy,x=0,y=96,z=8,distance=..16]
setblock 0 97 14 minecraft:target keep
setblock 0 97 15 minecraft:polished_blackstone_bricks keep
fill -10 96 16 10 104 16 minecraft:deepslate_tiles keep
summon minecraft:iron_golem 0.5 96 8.5 {Tags:["ax07_dummy"],Health:4.0f,NoAI:1b,Silent:1b,PersistenceRequired:1b,Rotation:[180f,0f]}
summon minecraft:iron_golem -1.45 96 10.75 {Tags:["ax07_dummy"],NoAI:1b,Silent:1b,PersistenceRequired:1b,Rotation:[180f,0f]}
summon minecraft:iron_golem 2.45 96 10.75 {Tags:["ax07_dummy"],NoAI:1b,Silent:1b,PersistenceRequired:1b,Rotation:[180f,0f]}
