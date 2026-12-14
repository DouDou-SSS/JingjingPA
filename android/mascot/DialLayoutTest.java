package local.pa.lx04;

/** Check the actual app classes before any preferences or gateway can override them. */
public final class DialLayoutTest {
    public static void main(String[] args) throws Exception {
        DialLayout d = DialLayout.current;
        String[] keys = {"width","height","x","y","stroke","density","gap","corner","colon",
            "seconds","hour12","idle","size","variation","brightness","glow","twinkle",
            "colorA","colorB","colorC","colorD","mix","background","speed","drift","flight","bend","trail"};
        if (args.length != keys.length) throw new AssertionError("Incomplete defaults");
        String[] values = new String[keys.length];
        for (String arg : args) {
            String[] pair = arg.split("=");
            int index = java.util.Arrays.asList(keys).indexOf(pair[0]);
            if (index < 0 || values[index] != null ||
                    DialLayout.class.getDeclaredField(pair[0]).getInt(d) != Integer.parseInt(pair[1]))
                throw new AssertionError(arg);
            values[index] = pair[1];
        }
        String expected = "2," + String.join(",", values);
        if (!expected.equals(d.wire) || !expected.equals(DialLayout.parse(expected).wire))
            throw new AssertionError("Unexpected v2 defaults");
        DialLayout legacy = DialLayout.parse("91,52,-30,0");
        if (!legacy.wire.equals("2,91,52,-30,0," + String.join(",", java.util.Arrays.copyOfRange(values,4,values.length))))
            throw new AssertionError("Legacy layout lost the other defaults");
        String custom = "2,84,59,16,-40,44,57,30,8,135,0,1,18,82,62,122,135,128,1,2,3,4,24,0,68,185,790,50,80";
        if (!custom.equals(DialLayout.parse(custom).wire) || DialLayout.parse("100,68,1,0") != null)
            throw new AssertionError("Custom layout handling");
        System.out.println("PASS APK defaults, all 28 fields, v2 wire order, legacy and custom layouts");
    }
}
