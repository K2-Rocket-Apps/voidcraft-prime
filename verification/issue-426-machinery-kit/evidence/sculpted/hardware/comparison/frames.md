| Scene | Tree | Run | Frames | Mean ms | p50 | p95 | p99 | Max | Over 50 ms | 1-min load | Settled | Within 16.67 ms mean |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| interior | baseline | 1 | 28054 | 0.53 | 0.44 | 1.02 | 1.81 | 8.97 | 0 | ? | true | yes |
| interior | baseline | 2 | 27539 | 0.54 | 0.46 | 0.98 | 1.92 | 8.58 | 0 | ? | true | yes |
| interior | candidate | 1 | 28479 | 0.53 | 0.45 | 0.86 | 1.58 | 8.56 | 0 | ? | true | yes |
| interior | candidate | 2 | 28187 | 0.53 | 0.47 | 0.82 | 1.42 | 7.47 | 0 | ? | true | yes |
| exterior | baseline | 1 | 34792 | 0.43 | 0.39 | 0.57 | 1.22 | 7.67 | 0 | ? | true | yes |
| exterior | baseline | 2 | 30467 | 0.49 | 0.41 | 0.91 | 1.56 | 8.25 | 0 | ? | true | yes |
| exterior | candidate | 1 | 31408 | 0.48 | 0.41 | 0.82 | 1.49 | 7.95 | 0 | ? | true | yes |
| exterior | candidate | 2 | 32772 | 0.46 | 0.41 | 0.69 | 1.27 | 6.64 | 0 | ? | true | yes |
| worst | baseline | 1 | 34845 | 0.43 | 0.39 | 0.61 | 1.21 | 7.48 | 0 | ? | true | yes |
| worst | baseline | 2 | 33218 | 0.45 | 0.40 | 0.69 | 1.30 | 7.72 | 0 | ? | true | yes |
| worst | candidate | 1 | 30150 | 0.50 | 0.46 | 0.74 | 1.32 | 7.17 | 0 | ? | true | yes |
| worst | candidate | 2 | 29140 | 0.51 | 0.46 | 0.81 | 1.46 | 10.81 | 0 | ? | true | yes |

- baseline run 1 host: `renderer='NVIDIA GeForce RTX 4070 Laptop GPU/PCIe/SSE2' vendor='NVIDIA Corporation' gl='3.2.0 NVIDIA 617.14' cpu='16x AMD Ryzen 7 8845HS w/ Radeon 780M Graphics' window=1280x720 renderDistance=12 graphics=fancy maxFps=260 vsync=false java=17.0.20.1`
- baseline run 1 atlas: `blocks=1024x512 mipLevels=4 sprites=1732 voidcraftSprites=146 bytesWithMips=2793472`

- baseline run 2 host: `renderer='NVIDIA GeForce RTX 4070 Laptop GPU/PCIe/SSE2' vendor='NVIDIA Corporation' gl='3.2.0 NVIDIA 617.14' cpu='16x AMD Ryzen 7 8845HS w/ Radeon 780M Graphics' window=1280x720 renderDistance=12 graphics=fancy maxFps=260 vsync=false java=17.0.20.1`
- baseline run 2 atlas: `blocks=1024x512 mipLevels=4 sprites=1732 voidcraftSprites=146 bytesWithMips=2793472`

- candidate run 1 host: `renderer='NVIDIA GeForce RTX 4070 Laptop GPU/PCIe/SSE2' vendor='NVIDIA Corporation' gl='3.2.0 NVIDIA 617.14' cpu='16x AMD Ryzen 7 8845HS w/ Radeon 780M Graphics' window=1280x720 renderDistance=12 graphics=fancy maxFps=260 vsync=false java=17.0.20.1`
- candidate run 1 atlas: `blocks=1024x1024 mipLevels=4 sprites=1928 voidcraftSprites=342 bytesWithMips=5586944`

- candidate run 2 host: `renderer='NVIDIA GeForce RTX 4070 Laptop GPU/PCIe/SSE2' vendor='NVIDIA Corporation' gl='3.2.0 NVIDIA 617.14' cpu='16x AMD Ryzen 7 8845HS w/ Radeon 780M Graphics' window=1280x720 renderDistance=12 graphics=fancy maxFps=260 vsync=false java=17.0.20.1`
- candidate run 2 atlas: `blocks=1024x1024 mipLevels=4 sprites=1928 voidcraftSprites=342 bytesWithMips=5586944`
