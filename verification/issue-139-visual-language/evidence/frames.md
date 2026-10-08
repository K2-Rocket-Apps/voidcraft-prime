| Scene | Assets | Run | Frames | Mean ms | p50 | p95 | p99 | Max | Over 50 ms | 1-min load | Settled | Within 50 ms mean |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| interior | placeholder | 1 | 698 | 21.48 | 21.03 | 25.09 | 27.61 | 32.35 | 0 | 12.21 | true | yes |
| interior | placeholder | 2 | 621 | 24.13 | 24.25 | 28.32 | 30.34 | 35.66 | 0 | 14.52 | true | yes |
| interior | production | 1 | 392 | 38.22 | 36.11 | 47.81 | 59.15 | 66.85 | 14 | 16.37 | true | yes |
| interior | production | 2 | 399 | 37.52 | 35.43 | 48.43 | 52.98 | 56.97 | 9 | 18.49 | true | yes |
| exterior | placeholder | 1 | 725 | 20.69 | 19.89 | 25.14 | 38.33 | 47.67 | 0 | 11.80 | true | yes |
| exterior | placeholder | 2 | 619 | 24.20 | 24.75 | 29.19 | 32.24 | 41.40 | 0 | 13.29 | true | yes |
| exterior | production | 1 | 731 | 20.51 | 19.98 | 24.81 | 26.47 | 33.32 | 0 | 16.48 | true | yes |
| exterior | production | 2 | 762 | 19.69 | 19.28 | 23.60 | 26.24 | 29.47 | 0 | 16.49 | true | yes |
| worst | placeholder | 1 | 811 | 18.50 | 18.09 | 22.35 | 25.36 | 29.60 | 0 | 12.08 | true | yes |
| worst | placeholder | 2 | 784 | 19.13 | 18.85 | 23.63 | 26.62 | 31.31 | 0 | 16.00 | true | yes |
| worst | production | 1 | 286 | 52.40 | 51.73 | 56.54 | 75.98 | 87.25 | 251 | 16.57 | true | **no** |
| worst | production | 2 | 269 | 55.61 | 51.77 | 76.51 | 85.92 | 89.21 | 200 | 16.24 | true | **no** |

- placeholder run 1 host: `renderer='llvmpipe (LLVM 22.1.8, 256 bits)' vendor='Mesa' gl='4.6 (Core Profile) Mesa 26.2.3' cpu='16x AMD Ryzen 7 8845HS w/ Radeon 780M Graphics' window=1280x720 renderDistance=12 graphics=fancy maxFps=260 vsync=false java=17.0.17`
- placeholder run 1 atlas: `blocks=1024x512 mipLevels=4 sprites=1725 voidcraftSprites=139 bytesWithMips=2793472`

- placeholder run 2 host: `renderer='llvmpipe (LLVM 22.1.8, 256 bits)' vendor='Mesa' gl='4.6 (Core Profile) Mesa 26.2.3' cpu='16x AMD Ryzen 7 8845HS w/ Radeon 780M Graphics' window=1280x720 renderDistance=12 graphics=fancy maxFps=260 vsync=false java=17.0.17`
- placeholder run 2 atlas: `blocks=1024x512 mipLevels=4 sprites=1725 voidcraftSprites=139 bytesWithMips=2793472`

- production run 1 host: `renderer='llvmpipe (LLVM 22.1.8, 256 bits)' vendor='Mesa' gl='4.6 (Core Profile) Mesa 26.2.3' cpu='16x AMD Ryzen 7 8845HS w/ Radeon 780M Graphics' window=1280x720 renderDistance=12 graphics=fancy maxFps=260 vsync=false java=17.0.17`
- production run 1 atlas: `blocks=1024x512 mipLevels=4 sprites=1732 voidcraftSprites=146 bytesWithMips=2793472`

- production run 2 host: `renderer='llvmpipe (LLVM 22.1.8, 256 bits)' vendor='Mesa' gl='4.6 (Core Profile) Mesa 26.2.3' cpu='16x AMD Ryzen 7 8845HS w/ Radeon 780M Graphics' window=1280x720 renderDistance=12 graphics=fancy maxFps=260 vsync=false java=17.0.17`
- production run 2 atlas: `blocks=1024x512 mipLevels=4 sprites=1732 voidcraftSprites=146 bytesWithMips=2793472`
