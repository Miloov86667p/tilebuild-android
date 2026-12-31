ServerEvents.commandRegistry(event => {
  const { commands: Commands } = event
  event.register(Commands.literal('sborka_igrok').requires(s => s.hasPermission(4)).executes(ctx => {
    try {
      let F = Java.loadClass('net.neoforged.neoforge.common.util.FakePlayerFactory')
      let lv = ctx.source.level, p = F.getMinecraft(lv), H = Java.loadClass('net.minecraft.world.InteractionHand')
      p.inventory.clearContent()
      let st = Item.of('create:schematic[create:schematic_deployed=true,create:schematic_anchor=[I;8,220,8],create:schematic_file="proverka.nbt",create:schematic_owner="Miloov",create:schematic_rotation="none",create:schematic_mirror="none",create:schematic_bounds=[I;7,5,7]]')
      p.inventory.setItem(5, st); p.inventory.setItem(0, Item.of('kubejs:build_kit', 3))
      console.info('[тест] чертёж ' + sbFind(p) + ' наборов ' + sbKits(p) + ' творч ' + p.isCreative() + ' uuid ' + p.uuid + ' имя ' + p.username)
      p.tell(Text.gold('x')); p.setStatusMessage(Text.gold('x'))
      console.info('[тест] старт ' + sbStart(p, sbFind(p), lv, true, ctx.source.server))
      edEat(ctx.source.server, p, Item.of('minecraft:bread')); edEat(ctx.source.server, p, Item.of('minecraft:bread')); edEat(ctx.source.server, p, Item.of('minecraft:apple'))
      console.info('[тест] еда ' + edList(ctx.source.server, String(p.uuid)).join())
      global.zzp = p
    } catch (err) { console.error('[тест] ' + err) }
    return 1
  }))
  event.register(Commands.literal('sborka_igrok2').requires(s => s.hasPermission(4)).executes(ctx => {
    try {
      let p = global.zzp, H = Java.loadClass('net.minecraft.world.InteractionHand')
      console.info('[тест] осталось наборов ' + sbKits(p))
      p.gameMode.useItem(p, ctx.source.level, p.inventory.getItem(0), H.MAIN_HAND)
      console.info('[тест] ПКМ 1: задач ' + sbJobs.length + ' ждёт ' + Object.keys(sbAsk).length)
    } catch (err) { console.error('[тест] ' + err) }
    return 1
  }))
  event.register(Commands.literal('sborka_vzryv').requires(s => s.hasPermission(4)).executes(ctx => {
    ctx.source.level.createExplosion(12, 203, 12).strength(5).causesFire(false).explosionMode('tnt').explode()
    return 1
  }))
})
LevelEvents.afterExplosion(event => { try { console.info('[тест] взрыв ' + event.affectedBlocks.size() + ' ' + event.x + ' ' + event.level.dimension + ' boom ' + event.server.persistentData.getInt('zz')) } catch (err) { console.error('[тест] взрыв ' + err) } })
