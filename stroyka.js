// Строительный набор: сам собирает поставленный чертёж Create
const SbPrinter = Java.loadClass('com.simibubi.create.content.schematics.SchematicPrinter')
const SbHelper = Java.loadClass('com.simibubi.create.foundation.utility.BlockHelper')
const SbComp = Java.loadClass('com.simibubi.create.AllDataComponents')
const SB_PER_KIT = 500      // блоков на один набор
const SB_PER_TICK = 24      // блоков за такт
const SB_SCAN = 6000        // клеток за такт
const SB_MAX = 60000        // самый большой чертёж
const SB_KIT = 'kubejs:build_kit'
const SB_BAD = /(^create:creative_)|(:creative_)|(_creative$)|command_block|bedrock|barrier$|structure_block|jigsaw|minecraft:light$|spawner|end_portal/
const SB_ENT = /^(create|simulated|aeronautics|offroad|createpropulsion|immersive_paintings):|minecraft:(painting|item_frame|glow_item_frame|armor_stand)$/
let sbJobs = []
let sbAsk = {}

function sbFind(player) {
  const inv = player.inventory
  for (let i = 0; i < inv.getContainerSize(); i++) {
    let st = inv.getItem(i)
    if (st.isEmpty() || String(st.id) != 'create:schematic') continue
    if (st.get(SbComp.SCHEMATIC_DEPLOYED) == true && st.get(SbComp.SCHEMATIC_ANCHOR) != null) return st
  }
  return null
}
function sbOpen(stack, level) {
  const p = new SbPrinter()
  p.loadSchematic(stack, level, true)
  return p.isLoaded() && !p.isErrored() ? p : null
}
function sbName(state) { return String(state.getBlockHolder().getRegisteredName()) }
function sbTell(job, text) { if (job.player) job.player.tell(text); else console.info('[стройка] ' + text.getString()) }
function sbBar(job, text) { if (job.player) job.player.setStatusMessage(text) }
function sbStart(player, stack, level, build, server) {
  const printer = sbOpen(stack, level)
  if (!printer) return false
  sbJobs.push({ player: player, stack: stack.copy(), level: level, printer: printer, phase: 'count', total: 0, bad: 0, done: 0, kept: 0, build: build, key: String(stack.get(SbComp.SCHEMATIC_FILE)) + '|' + String(stack.get(SbComp.SCHEMATIC_ANCHOR)) })
  return true
}
function sbKits(player) {
  let n = 0
  const inv = player.inventory
  for (let i = 0; i < inv.getContainerSize(); i++) { let st = inv.getItem(i); if (String(st.id) == SB_KIT) n += st.count }
  return n
}
function sbTake(player, need) {
  const inv = player.inventory
  for (let i = 0; i < inv.getContainerSize() && need > 0; i++) {
    let st = inv.getItem(i)
    if (String(st.id) != SB_KIT) continue
    let k = Math.min(need, st.count); st.shrink(k); need -= k
  }
}
function sbCounted(job) {
  const need = Math.max(1, Math.ceil(job.total / SB_PER_KIT))
  job.need = need
  if (job.total > SB_MAX) { sbTell(job, Text.red(`Слишком большой чертёж: ${job.total} блоков, а можно до ${SB_MAX}.`)); return false }
  if (job.total == 0) { sbTell(job, Text.red('В чертеже нет блоков, которые можно поставить. Возможно, не хватает модов.')); return false }
  if (!job.player) return true
  const free = job.player.isCreative(), have = sbKits(job.player), id = String(job.player.uuid)
  if (!job.build) {
    sbAsk[id] = { key: job.key, until: job.level.getGameTime() + 600 }
    sbTell(job, Text.gold(`Чертёж: ${job.total} блоков. Нужно наборов: ${need}, у тебя: ${have}.`))
    if (job.bad) sbTell(job, Text.gray(`Творческих блоков: ${job.bad}. Их набор не ставит, поставишь сам.`))
    sbTell(job, free || have >= need ? Text.green('Нажми ещё раз, и стройка начнётся. На её месте всё заменится, сундуки и машины останутся.') : Text.red('Наборов не хватает. Сделай ещё.'))
    return false
  }
  if (!free && have < need) { sbTell(job, Text.red(`Нужно наборов: ${need}, а у тебя ${have}.`)); return false }
  if (!free) sbTake(job.player, need)
  return true
}
function sbStep(job) {
  let cells = 0, placed = 0
  while (cells < SB_SCAN && placed < SB_PER_TICK) {
    cells++
    if (!job.printer.advanceCurrentPos()) return true
    if (job.phase == 'count') {
      job.printer.handleCurrentTarget((pos, state, be) => {
        if (state.isAir()) return
        if (SB_BAD.test(sbName(state))) job.bad++; else job.total++
      }, (pos, ent) => { })
      continue
    }
    if (!job.printer.shouldPlaceCurrent(job.level)) continue
    job.printer.handleCurrentTarget((pos, state, be) => {
      if (state.isAir() || SB_BAD.test(sbName(state))) return
      if (job.level.getBlockEntity(pos) != null) { job.kept++; return }
      let data = SbHelper.prepareBlockEntityData(job.level, state, be)
      SbHelper.placeSchematicBlock(job.level, state, pos, null, data)
      job.done++; placed++
      job.last = pos
    }, (pos, ent) => {
      if (SB_ENT.test(String(ent.type))) job.level.addFreshEntity(ent)
    })
  }
  return false
}
ServerEvents.tick(event => {
  if (sbJobs.length == 0) return
  const left = []
  for (let job of sbJobs) {
    let more = true
    try {
      if (sbStep(job)) {
        if (job.phase == 'count') {
          more = sbCounted(job)
          if (more) { job.phase = 'build'; job.printer = sbOpen(job.stack, job.level); more = job.printer != null; if (more) sbTell(job, Text.green('Стройка началась!')) }
        } else {
          more = false
          job.printer.sendBlockUpdates(job.level)
          sbTell(job, Text.green(`Готово! Поставлено блоков: ${job.done}.`))
          if (job.kept) sbTell(job, Text.gray(`Не тронуты твои машины и сундуки: ${job.kept}.`))
          if (job.player) event.server.runCommandSilent(`execute at ${job.player.username} run playsound minecraft:ui.toast.challenge_complete player ${job.player.username} ~ ~ ~ 0.7 1`)
        }
      } else if (job.phase == 'build' && job.last && job.level.getGameTime() % 4 == 0) {
        let p = job.last, d = String(job.level.dimension)
        event.server.runCommandSilent(`execute in ${d} run particle minecraft:poof ${p.x} ${p.y} ${p.z} 0.6 0.6 0.6 0.01 6`)
        event.server.runCommandSilent(`execute in ${d} run playsound minecraft:block.metal.place block @a[distance=..40] ${p.x} ${p.y} ${p.z} 0.5 1.2`)
        sbBar(job, Text.gold(`Стройка: ${Math.min(100, Math.floor(job.done * 100 / job.total))}%`))
      }
    } catch (err) {
      more = false
      console.error('[стройка] ' + err)
      sbTell(job, Text.red('Стройка остановилась из-за ошибки в чертеже. Наборы вернул.'))
      if (job.player && job.phase == 'build' && !job.player.isCreative()) job.player.give(Item.of(SB_KIT, job.need))
    }
    if (more) left.push(job)
  }
  sbJobs = left
})
ItemEvents.rightClicked(SB_KIT, event => {
  const p = event.player, id = String(p.uuid)
  if (sbJobs.some(j => j.player && String(j.player.uuid) == id)) { p.tell(Text.gold('Подожди, прошлая стройка ещё идёт.')); return }
  const st = sbFind(p)
  if (!st) { p.tell(Text.red('Нет поставленного чертежа. Возьми чертёж в руку, наведи голограмму и нажми ПКМ. Потом снова этот набор.')); return }
  const key = String(st.get(SbComp.SCHEMATIC_FILE)) + '|' + String(st.get(SbComp.SCHEMATIC_ANCHOR))
  const ask = sbAsk[id], go = ask && ask.key == key && ask.until > event.level.getGameTime()
  delete sbAsk[id]
  if (!sbStart(p, st, event.level, !!go, event.server)) p.tell(Text.red('Файл чертежа на сервере не найден. Загрузи его в схематичном столе ещё раз.'))
})
// проверка из консоли
ServerEvents.commandRegistry(event => {
  const { commands: Commands, arguments: Arguments } = event
  event.register(Commands.literal('sborka_stroyka').requires(s => s.hasPermission(4)).executes(ctx => {
    try {
      const lv = ctx.source.level
      const SI = Java.loadClass('com.simibubi.create.content.schematics.SchematicItem')
      const BP = Java.loadClass('net.minecraft.core.BlockPos')
      console.info('[стройка] шаг 1')
      const st = SI.create(lv, 'proverka.nbt', 'Miloov')
      console.info('[стройка] шаг 2 ' + st)
      st.set(SbComp.SCHEMATIC_DEPLOYED, true)
      console.info('[стройка] шаг 3')
      st.set(SbComp.SCHEMATIC_ANCHOR, new BP(8, 200, 8))
      console.info('[стройка] шаг 4 ' + st.get(SbComp.SCHEMATIC_DEPLOYED) + ' ' + st.get(SbComp.SCHEMATIC_ANCHOR))
      console.info('[стройка] проверка: ' + sbStart(null, st, lv, true, ctx.source.server))
    } catch (err) { console.error('[стройка] ' + err + ' ' + (err.stack || '')) }
    return 1
  }))
})
