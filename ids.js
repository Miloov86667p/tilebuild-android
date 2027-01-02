let out9 = []
Ingredient.of(/^(zerocontact|storagedrawers):.*/).itemIds.forEach(i => out9.push(String(i)))
console.info('IDS9 ' + out9.length + ' ' + out9.join(','))
