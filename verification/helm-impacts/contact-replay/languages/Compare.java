package dev.voidcraft.adapter.vs;
import java.nio.*;
import java.util.*;
public class Compare {
    static native void batch(DoubleBuffer b,int n,int mode);
    static void run(DoubleBuffer b,int n,int mode) {
        if(mode!=0){batch(b,n,mode);return;}
        for(int i=0;i<8*n;i+=8) {
            var q=Stroke.step(b.get(i),-b.get(i+1),1./60,b.get(i+2),b.get(i+3),b.get(i+4),.03,0);
            b.put(i+5,q.impulse()); b.put(i+6,q.plastic()); b.put(i+7,q.spent());
        }
    }
    static double blackhole=0;
    public static void main(String[] argv){
        System.load(argv[0]);
        System.out.println("n,engine,nanos_p50,nanos_p95,nanos_p99,nanos_max");
        for(int n:new int[]{1,64,1024,16384}) {
            double[][] out=new double[3][];
            DoubleBuffer[] b=new DoubleBuffer[3];
            for(int mode=0;mode<3;mode++){
                b[mode]=ByteBuffer.allocateDirect(8*n*8).order(ByteOrder.nativeOrder()).asDoubleBuffer();
                var rand=new SplittableRandom(6321);
                for(int i=0;i<n;i++){
                    b[mode].position(i*8);
                    b[mode].put(rand.nextDouble(2,300)).put(rand.nextDouble(0,1.6))
                        .put(rand.nextDouble(500,2000000)).put(rand.nextDouble(100000,1e8)).put(rand.nextDouble(.01,2));
                }
                b[mode].rewind();
                run(b[mode],n,mode);
                for(int i=0;i<n*8;i++) {
                    double v=b[mode].get(i),expected=b[0].get(i);
                    if(!Double.isFinite(v)||Math.abs(v-expected)>1e-8*Math.max(1,Math.abs(expected))) throw new AssertionError(i+" "+v+" vs "+expected);
                }
            }
            int reps=Math.max(180,Math.min(20000,400000/n));
            for(int i=0;i<reps;i++)for(int mode=0;mode<3;mode++)run(b[mode],n,mode);
            long[][] samples=new long[3][reps];
            for(int i=0;i<reps;i++)for(int j=0;j<3;j++){
                int mode=(i+j)%3;
                b[mode].put(0,2+(i%299));
                long t=System.nanoTime();
                run(b[mode],n,mode);
                samples[mode][i]=System.nanoTime()-t;
                blackhole+=b[mode].get(7+(i%n)*8);
            }
            for(int m=0;m<3;m++){
                var a=samples[m];Arrays.sort(a);
                System.out.println(n+","+List.of("Java","C++","Rust").get(m)+","+a[reps/2]+","+a[reps*95/100]+","+a[reps*99/100]+","+a[reps-1]);
            }
        }
        System.err.println("checksum "+blackhole);
    }
}
