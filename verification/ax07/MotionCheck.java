import dev.voidcraft.client.personal.AxMotion;
import dev.voidcraft.client.personal.PhaserHold;

/** No game or GPU needed. Replay identical simulation samples at different render cadences. */
public class MotionCheck {
    public static void main(String[] args) {
        double expected = replay(30);
        for (int hz : new int[] {60, 144, 240}) {
            if (Math.abs(replay(hz)-expected)>1e-8) throw new AssertionError("render rate changed state");
        }
        System.out.println("PASS fixed-tick motion, camera wrap, pose continuity, support hand and recoil");
    }

    static double replay(int rate) {
        AxMotion motion = new AxMotion();
        double total=0;
        for(int tick=0;tick<180;tick++) {
            boolean moving=tick>=10 && tick<105;
            boolean sprint=tick>=30 && tick<60;
            boolean air=tick>=40 && tick<54;
            motion.step(moving?(sprint?.29:.215):0, air?(47-tick)*.06:0,
                    !air,sprint,tick>=88 && tick<120,false,tick==12?358:0,0);
            for(int i=0;i<=rate/20;i++) {
                var pose=motion.pose((double)i/(rate/20),tick,0,0,0);
                var hold=PhaserHold.axFirst(pose,false);
                if(!Double.isFinite(hold.muzzle().y()) || hold.muzzle().y()>-.04)
                    throw new AssertionError("muzzle crosses eye "+tick);
                if(Math.abs(pose.yaw())>14 || Math.abs(pose.pitch())>9)
                    throw new AssertionError("unbounded camera impulse");
                if(hold.left()==null) throw new AssertionError("support arm lost");
            }
            var now=motion.pose(1,tick,0,0,0);
            var before=motion.pose(0,tick,0,0,0);
            if(Math.abs(now.pitch()-before.pitch())>3) throw new AssertionError("flick "+tick);
            total+=now.x()+now.pitch()+now.yaw();
        }
        for(int mode=0;mode<4;mode++)
            if(AxMotion.recoil(mode,1)<=0 || Math.abs(AxMotion.recoil(mode,40))>.001)
                throw new AssertionError("recovery");
        return total;
    }
}
