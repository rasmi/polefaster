package org.openpole.polefaster.core

import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray

/**
 * Reads stars.bin with Node's fs: from POLEFASTER_STARS (set by the Gradle test
 * task), or by looking for core/src/commonMain/resources from the working
 * directory up.
 */
@JsFun(
    """() => {
  const fs = process.getBuiltinModule('node:fs');
  const path = process.getBuiltinModule('node:path');
  let file = process.env.POLEFASTER_STARS;
  for (let dir = process.cwd(), i = 0; !file && i < 10; dir = path.dirname(dir), i++) {
    const candidate = path.join(dir, 'core/src/commonMain/resources/polefaster/stars.bin');
    if (fs.existsSync(candidate)) file = candidate;
  }
  if (!file) throw new Error('stars.bin not found: set POLEFASTER_STARS');
  const b = fs.readFileSync(file);
  return new Int8Array(b.buffer, b.byteOffset, b.length);
}""",
)
private external fun readCatalog(): Int8Array

actual fun testCatalogBytes(): ByteArray = readCatalog().toByteArray()
