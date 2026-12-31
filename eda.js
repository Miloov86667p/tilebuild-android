// Новая еда добавляет здоровье: +1 за каждое новое блюдо, до +40
const ED_MAX = 40
function edStore(server) {
  if (!server.persistentData.contains('sborka_food')) server.persistentData.put('sborka_food', {})
  return server.persistentData.getCompound('sborka_food')
}
function edList(server, id) { const s = edStore(server).getString(id); return s ? String(s).split(',') : [] }
function edApply(server, player, n) { server.runCommandSilent(`attribute ${player.username} minecraft:generic.max_health base set ${20 + Math.min(n, ED_MAX)}`) }
function edEat(server, p, item) {
  const id = String(p.uuid), food = String(item.id), list = edList(server, id)
  if (list.indexOf(food) >= 0) return
  list.push(food)
  edStore(server).putString(id, list.join(','))
  const n = list.length
  edApply(server, p, n)
  if (n <= ED_MAX) {
    p.tell(Text.gold('Новая еда: ').append(item.hoverName).append(Text.green('  +1 к здоровью')).append(Text.gray(`  (всего блюд: ${n})`)))
    p.heal(1)
    server.runCommandSilent(`execute at ${p.username} run playsound minecraft:entity.player.levelup player ${p.username} ~ ~ ~ 0.5 1.5`)
    server.runCommandSilent(`execute at ${p.username} run particle minecraft:heart ~ ~2 ~ 0.4 0.3 0.4 0 5`)
  }
  ;[5, 10, 20, 40].forEach(k => { if (n >= k) server.runCommandSilent(`advancement grant ${p.username} only sborka:food_${k}`) })
}
ItemEvents.foodEaten(event => { if (event.player) edEat(event.server, event.player, event.item) })
PlayerEvents.loggedIn(event => { const n = edList(event.server, String(event.player.uuid)).length; if (n) edApply(event.server, event.player, n) })
PlayerEvents.respawned(event => { const n = edList(event.server, String(event.player.uuid)).length; if (n) edApply(event.server, event.player, n) })

// Счётчик разрушений: взрывы рядом с игроком
LevelEvents.afterExplosion(event => {
  const n = event.affectedBlocks.size()
  if (n < 3) return
  let best = null, bd = 90000
  event.server.players.forEach(p => {
    if (String(p.level.dimension) != String(event.level.dimension)) return
    let dx = p.x - event.x, dy = p.y - event.y, dz = p.z - event.z, d = dx * dx + dy * dy + dz * dz
    if (d < bd) { bd = d; best = p }
  })
  if (!best) return
  const tag = event.server.persistentData, key = 'sborka_boom_' + best.uuid
  const sum = tag.getInt(key) + n
  tag.putInt(key, sum)
  best.setStatusMessage(Text.gold(`Разрушено блоков: +${n}, всего ${sum}`))
  ;[100, 1000, 5000, 20000].forEach(k => { if (sum >= k) event.server.runCommandSilent(`advancement grant ${best.username} only sborka:boom_${k}`) })
})
