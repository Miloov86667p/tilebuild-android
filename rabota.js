// Главный путь: «посмотри на работающую машину». Раз в полсекунды смотрим, на что глядит игрок
const RB_SPIN = { 'create:deployer': 'create_deployer' }
function rbCheck(level, pos) {
  let be = level.getBlockEntity(pos)
  if (!be) return ''
  let id = String(level.getBlock(pos).id)
  if (RB_SPIN[id]) return Math.abs(Number(be.getSpeed())) > 0 ? RB_SPIN[id] : ''
  if (id == 'bigreactors:basic_reactorcontroller' || id == 'bigreactors:reinforced_reactorcontroller') {
    let o = be.getMultiblockController()
    return o.isPresent() && o.get().isAssembled() && o.get().isMachineActive() ? 'reactor' : ''
  }
  return ''
}
function rbLook(server, p) {
  let hit = p.pick(5, 1, false)
  if (!hit || String(hit.getType()) != 'BLOCK') return
  let k = rbCheck(p.level, hit.getBlockPos())
  if (k) server.runCommandSilent(`advancement grant ${p.username} only sborka:work_${k}`)
}
ServerEvents.tick(event => {
  if (event.server.tickCount % 10 != 0) return
  event.server.players.forEach(p => { try { rbLook(event.server, p) } catch (e) { console.warn('rabota: ' + e) } })
})
