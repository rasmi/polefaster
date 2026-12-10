#!/usr/bin/env python3
"""Build PoleFaster's star catalog from the Hipparcos main catalog.

Input: HEASARC's copy of the Hipparcos main catalog (ESA 1997, I/239),
  https://heasarc.gsfc.nasa.gov/FTP/heasarc/dbase/tdat_files/heasarc_hipparcos.tdat.gz
Output: core/src/commonMain/resources/polefaster/stars.bin

Keeps every star within CAP_DEG of either celestial pole down to MAG_LIMIT.
Positions are ICRS at epoch J1991.25 with proper motions; the app moves
them to the observing date.

Format (big-endian):
  magic "PFSC", int32 version (1), float64 epoch (Julian year), int32 count,
  then per star: int32 HIP, float32 x, y, z (unit vector, ICRS),
  float32 pmRA*cos(dec), pmDec (mas/yr), int16 magnitude * 100.
Stars are sorted brightest first. Magnitude is Hipparcos Hp (a broad band
closer to the camera's response than V), or V when Hp is missing.
"""
import gzip, math, struct, sys

CAP_DEG = 25.0
MAG_LIMIT = 10.0

def main(src, dst):
    stars = []
    fields = None
    with gzip.open(src, "rt", encoding="latin-1") as f:
        in_data = False
        for line in f:
            if line.startswith("line[1] = "):
                fields = line[len("line[1] = "):].split()
            if line.startswith("<DATA>"):
                in_data = True
                continue
            if not in_data or line.startswith("<END>"):
                continue
            col = dict(zip(fields, line.rstrip("\n").split("|")))
            try:
                ra = float(col["ra_deg"]); dec = float(col["dec_deg"])
                pmra = float(col["pm_ra"]); pmdec = float(col["pm_dec"])
            except ValueError:
                continue  # no astrometric solution
            if abs(dec) < 90.0 - CAP_DEG:
                continue
            mag = col["hip_mag"] or col["vmag"]
            if not mag:
                continue
            mag = float(mag)
            if mag > MAG_LIMIT:
                continue
            r, d = math.radians(ra), math.radians(dec)
            stars.append((mag, int(col["hip_number"]), math.cos(d) * math.cos(r),
                          math.cos(d) * math.sin(r), math.sin(d), pmra, pmdec))
    stars.sort()
    with open(dst, "wb") as out:
        out.write(b"PFSC")
        out.write(struct.pack(">idi", 1, 1991.25, len(stars)))
        for mag, hip, x, y, z, pmra, pmdec in stars:
            out.write(struct.pack(">ifffffh", hip, x, y, z, pmra, pmdec, round(mag * 100)))
    north = sum(1 for s in stars if s[4] > 0)
    print(f"{len(stars)} stars ({north} north, {len(stars) - north} south) -> {dst}")

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
