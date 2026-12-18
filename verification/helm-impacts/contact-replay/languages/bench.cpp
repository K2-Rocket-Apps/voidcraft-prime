#include <jni.h>
#include <algorithm>
#include <cmath>
extern "C" void rust_plate(double*,int);
extern "C" JNIEXPORT void JNICALL Java_dev_voidcraft_adapter_vs_Compare_batch(JNIEnv *env,jclass,jobject buffer,jint n,jint mode) {
    if(n<0 || env->GetDirectBufferCapacity(buffer)<8LL*n)return;
    auto p=static_cast<double*>(env->GetDirectBufferAddress(buffer));
    if(!p)return;
    if(mode==2) {rust_plate(p,n);return;}
    auto phi=[](double u){return u<=0?0:u<.03?.5*u*u/.03:u-.015;};
    for(int i=0;i<n;++i,p+=8) {
        const double v=p[0],x=-p[1],m=p[2],f=p[3],depth=p[4],dt=1./60;
        if(x+v*dt<=0){p[5]=p[6]=p[7]=0;continue;}
        double lo=0,hi=f*dt;
        for(int it=0;it<50;it++){
            double j=(lo+hi)/2,s=dt*(v-.525*j/m);
            double slope=std::abs(s)<1e-10?0:f*phi(std::min(depth,x+s))/s;
            if(j<dt*slope)lo=j;else hi=j;
        }
        double j=(lo+hi)/2,end=x+dt*(v-.525*j/m);
        double next=end>=depth?depth:std::max(0.,end-.03);
        p[5]=j;p[6]=next;p[7]=end>=depth?f*phi(depth):f*next;
    }
}
