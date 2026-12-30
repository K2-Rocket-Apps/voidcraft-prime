"""Synthesize AX-07 one-shots from oscillators and filtered noise. No samples or music."""
from pathlib import Path
import subprocess
import numpy as np
import imageio_ffmpeg

root = Path(__file__).resolve().parents[2]
out = root / "modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/ax07"
out.mkdir(exist_ok=True)
rng = np.random.default_rng(707)
rate = 44100
for i, name in enumerate(("penetrator","scatter","heavy_beam","super_torpedo")):
    for j, action in enumerate(("fire","charge","impact","switch","cool")):
        if j==4:
            prior=rng
            rng=np.random.default_rng(887+i)
        length = [[.55,.67,1.42,.96],[.15,.23,.84,.45],[.48,.46,.74,1.68],[.44,.49,.55,.64],[.54,.69,1.23,1.48]][j][i]
        t = np.arange(round(rate*length))/rate
        x = t/length
        f = [1180,340,167,76][i]
        noise = rng.normal(size=len(t))
        def osc(freq):
            return np.sin(2*np.pi*np.cumsum(freq+t*0)/rate)
        def low(n):
            return np.convolve(noise,np.ones(n)/np.sqrt(n),'same')
        def env(k):
            return np.exp(-x*k)
        body = low(50)
        if j == 0:
            if i == 0:
                y = (osc(2380*env(14)+195)*.8+osc(110*env(6)+49)+low(7)*.58)*env(6)
            elif i == 1:
                y = (body+low(4)*.9+osc(185*env(6)+35))*env(5)*(1+.5*osc(34))
            elif i == 2:
                y = (.45*body+osc(84+osc(30)*5)+.45*osc(171+osc(13)*9)
                     +.13*osc(752+osc(61)*64))*(1+.17*osc(24))*(1-x**6)
            else:
                y = (.8*body+osc(146*env(9)+43)+.4*osc(118+262*x)+.35*low(8))*env(3)
            y += (noise*.56+osc(210*env(24)+48))*env(32)
        elif j == 1:
            y = (osc(f*(.62+x**2))+.38*osc(2*f*(.61+x**2))+.3*low(19))*(x**.73)*(1+.18*osc(18+18*x))
        elif j == 2:
            y = (low([5,11,18,65][i])+osc(f*.4*env(12)+46)+.48*body)*env(4)
            y += .5*noise*env(28)+.22*osc(f*1.7)*env(6)
            if i == 3:
                y += (low(138)+osc(73-35*x))*env(2)
        elif j==4:
            y=(low(4)*.63+osc(f*(.14+.65*env(4)))*.35+low(74)*.28)*np.sin(np.pi*x)**.5*env(1.8)
        else:
            y = .24*osc(f*(1.1-.64*x))*np.sin(np.pi*x)**2
            for k in range(2+i):
                u = x-.04-k*.72/(1+i)
                y += np.where(u>0,np.exp(-55*np.maximum(0,u))*(low(8)+.6*osc(f*.7)+osc(180)),0)
        y = np.tanh(y*.56)*np.minimum(1,t*800)*np.minimum(1,(1-x)*28)
        y *= [.29,.13,.24,.16,.13][j]/np.max(abs(y))
        subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-y','-f','f32le','-ar',str(rate),
            '-ac','1','-i','-','-c:a','libvorbis','-q:a','5',str(out/f"{name}_{action}.ogg")],
            input=y.astype('<f4').tobytes(),check=True)
        if j==4:
            rng=prior
