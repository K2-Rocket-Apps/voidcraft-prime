fn phi(u:f64)->f64{if u<=0. {0.}else if u<0.03{0.5*u*u/0.03}else{u-0.015}}
// SAFETY: the JNI shim checks buffer capacity and provides exclusive aligned f64 elements.
#[no_mangle]
pub unsafe extern "C" fn rust_plate(data:*mut f64,n:i32) {
    for p in std::slice::from_raw_parts_mut(data,n as usize*8).chunks_exact_mut(8) {
        let (v,x,m,f,h,dt)=(p[0],-p[1],p[2],p[3],p[4],1./60.);
        if x+v*dt<=0. {p[5]=0.;p[6]=0.;p[7]=0.;continue;}
        let (mut lo,mut hi)=(0.,f*dt);
        for _ in 0..50 {
            let j=(lo+hi)/2.;
            let s=dt*(v-0.525*j/m);
            let slope=if s.abs()<1e-10{0.}else{f*phi(h.min(x+s))/s};
            if j<dt*slope {lo=j;}else{hi=j;}
        }
        let j=(lo+hi)/2.;
        let end=x+dt*(v-0.525*j/m);
        let next=if end>=h {h}else{(end-0.03).max(0.)};
        p[5]=j;p[6]=next;p[7]=if end>=h{f*phi(h)}else{f*next};
    }
}
