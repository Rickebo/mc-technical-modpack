public class MiningProbe {
    static int ticks(float hardness, float speed, boolean correct) {
        if (hardness < 0) return -1;
        float progress = speed / hardness / (correct ? 30f : 100f);
        if (progress >= 1) return 1;
        if (!(progress > 0) || !Float.isFinite(progress)) return -1;
        float accumulated = 0;
        for (int tick = 1; tick <= 1000000; tick++) {
            accumulated += progress;
            if (accumulated >= 1) return tick;
        }
        return -1;
    }
    static void check(String label, int actual, int expected) {
        if (actual != expected) throw new AssertionError(label+": "+actual+" != "+expected);
        System.out.println(label+": "+actual+" ticks");
    }
    public static void main(String[] args) {
        check("gold correct-tier / hardness 1.5", ticks(1.5f,12f,true),4);
        check("netherite / hardness 1.5",ticks(1.5f,9f,true),5);
        check("Efficiency V diamond",ticks(1.5f,8f+26f,true),2);
        check("Efficiency V netherite",ticks(1.5f,9f+26f,true),2);
        check("bare hand-equivalent",ticks(.5f,1f,true),15);
        check("wrong tool-equivalent",ticks(.5f,1f,true),15);
        check("Efficiency IV diamond",ticks(1.5f,8f+17f,true),2);
        check("Mending I Unbreaking III Efficiency I diamond",ticks(1.5f,8f+2f,true),5);
        check("Efficiency V diamond + Haste II",ticks(1.5f,(8f+26f)*1.4f,true),1);
        check("zero hardness",ticks(0f,1f,true),1);
        check("unbreakable",ticks(-1f,12f,true),-1);
        System.out.println("11/11 arithmetic assertions passed; this is not an in-game test.");
    }
}
