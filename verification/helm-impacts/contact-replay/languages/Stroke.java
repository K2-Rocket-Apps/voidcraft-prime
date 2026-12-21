package dev.voidcraft.adapter.vs;

// One axial contact, constant strength until the last layer. Semi-implicit Euler, 20 equal VS substeps.
// x = signed intrusion, p = permanent recession. All quantities use SI units.
record Stroke(double impulse,double plastic,double spent,double stored,double numerical){
    static double primitive(double u,double yield){
        return u<=0 ? 0 : u<yield ? .5*u*u/yield : u-.5*yield;
    }
    static Stroke step(double v,double x,double dt,double m,double f,double depth,double yield,double p){
        if(p>=depth || Math.max(x,x+dt*v)<=p)return new Stroke(0,p,0,0,0);
        double lo=0,hi=f*dt;
        double before=f*primitive(x-p,yield);
        for(int it=0;it<50;it++){
            double j=(lo+hi)/2;
            double s=dt*(v-.525*j/m);
            double slope=Math.abs(s)<1e-10 ? f*Math.min(1,Math.max(0,(x-p)/yield))
                    :(f*primitive(Math.min(depth,x+s)-p,yield)-before)/s;
            if(j<dt*slope)lo=j;else hi=j;
        }
        double j=(lo+hi)/2;
        double end=x+dt*(v-.525*j/m);
        boolean failed=end>=depth;
        double next=failed?depth:Math.max(p,end-yield);
        double stored=failed?0:f*primitive(end-next,yield);
        double spent=failed?f*primitive(depth-p,yield):f*(next-p);
        return new Stroke(j,next,spent,stored,.025*j*j/m);
    }
}
