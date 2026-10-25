package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0136 D10: where the model went is read from what llama-server b11840 says as it starts. The fixtures are lines
 * of its real {@code -lv 4} startup logs with Gemma 4 E4B ({@code -c 8192}) on an HP Victus 16 on 2026-10-24: the
 * Vulkan build on the RTX 4070 Laptop GPU with every layer and with 21, on the integrated Radeon, and the processor
 * build, which prints "offloaded 43/43 layers to GPU" with every buffer on the processor.
 */
class LlamaStartupTest {

    static final String ALL_ON_RTX = """
            0.00.225.217 I cmn  common_param:   - Vulkan0 : NVIDIA GeForce RTX 4070 Laptop GPU (7948 MiB, 7180 MiB free)
            0.00.227.652 I cmn  common_param:   - Vulkan1 : AMD Radeon(TM) Graphics (48958 MiB, 46510 MiB free)
            0.00.227.667 I cmn  common_param:   - CPU     : AMD Ryzen 7 8845HS w/ Radeon 780M Graphics (63294 MiB, \
            42124 MiB free)
            0.00.767.732 I common_params_fit_impl: projected to use 3150 MiB of device memory vs. 7177 MiB of free \
            device memory
            0.00.839.739 I llama_model_loader: - kv   5:                               general.name str              \
            = gemma-4-E4B-it
            0.00.842.179 I llama_prepare_model_devices: using device Vulkan0 (NVIDIA GeForce RTX 4070 Laptop GPU) \
            (0000:01:00.0) - 7177 MiB free
            0.01.121.043 I print_info: general.name          = gemma-4-E4B-it
            0.01.517.244 I load_tensors: offloaded 43/43 layers to GPU
            0.01.517.249 I load_tensors:   CPU_Mapped model buffer size =  1512.00 MiB
            0.01.517.250 I load_tensors:   CPU_Mapped model buffer size =   680.00 MiB
            0.01.517.251 I load_tensors:      Vulkan0 model buffer size =  2851.04 MiB
            0.02.514.795 I llama_context: n_ctx                 = 8192
            0.02.515.713 I llama_kv_cache:    Vulkan0 KV buffer size =   128.00 MiB
            0.02.548.491 I llama_kv_cache:    Vulkan0 KV buffer size =    40.00 MiB
            0.02.579.769 I sched_reserve:    Vulkan0 compute buffer size =   131.02 MiB
            0.02.579.776 I sched_reserve: Vulkan_Host compute buffer size =    50.03 MiB
            """;

    static final String HALF_ON_RTX = """
            0.00.258.110 I cmn  common_param:   - Vulkan0 : NVIDIA GeForce RTX 4070 Laptop GPU (7948 MiB, 7180 MiB free)
            0.00.260.465 I cmn  common_param:   - Vulkan1 : AMD Radeon(TM) Graphics (48958 MiB, 46510 MiB free)
            0.00.924.282 I common_params_fit_impl: projected to use 1848 MiB of device memory vs. 7177 MiB of free \
            device memory
            0.01.007.028 I llama_prepare_model_devices: using device Vulkan0 (NVIDIA GeForce RTX 4070 Laptop GPU) \
            (0000:01:00.0) - 7177 MiB free
            0.01.414.048 I print_info: general.name          = gemma-4-E4B-it
            0.01.717.830 I load_tensors: offloaded 21/43 layers to GPU
            0.01.717.836 I load_tensors:   CPU_Mapped model buffer size =  2294.09 MiB
            0.01.717.856 I load_tensors:      Vulkan0 model buffer size =  1678.05 MiB
            0.02.610.531 I llama_kv_cache:        CPU KV buffer size =    96.00 MiB
            0.02.618.187 I llama_kv_cache:    Vulkan0 KV buffer size =    32.00 MiB
            0.02.627.873 I llama_kv_cache:        CPU KV buffer size =    38.00 MiB
            0.02.631.184 I llama_kv_cache:    Vulkan0 KV buffer size =     2.00 MiB
            0.02.688.655 I sched_reserve:    Vulkan0 compute buffer size =   136.07 MiB
            0.02.688.662 I sched_reserve: Vulkan_Host compute buffer size =    50.03 MiB
            """;

    static final String PROCESSOR_BUILD = """
            0.00.020.569 I cmn  common_param:   - CPU     : AMD Ryzen 7 8845HS w/ Radeon 780M Graphics (63294 MiB, \
            41490 MiB free)
            0.00.474.302 I common_params_fit_impl: projected to use 3210 MiB of host memory vs. 63294 MiB of total \
            host memory
            0.00.838.957 I print_info: general.name          = gemma-4-E4B-it
            0.01.033.808 I load_tensors: offloaded 43/43 layers to GPU
            0.01.033.811 I load_tensors:   CPU_Mapped model buffer size =  2244.51 MiB
            0.01.033.911 I load_tensors:   CPU_REPACK model buffer size =  2116.41 MiB
            0.01.928.660 I llama_kv_cache:        CPU KV buffer size =   128.00 MiB
            0.01.938.728 I llama_kv_cache:        CPU KV buffer size =    40.00 MiB
            0.01.945.526 I sched_reserve:        CPU compute buffer size =   116.03 MiB
            """;

    static final String ALL_ON_RADEON = """
            0.00.186.856 I cmn  common_param:   - Vulkan0 : NVIDIA GeForce RTX 4070 Laptop GPU (7948 MiB, 7180 MiB free)
            0.00.189.561 I cmn  common_param:   - Vulkan1 : AMD Radeon(TM) Graphics (48958 MiB, 46510 MiB free)
            0.01.003.166 I common_params_fit_impl: projected to use 3150 MiB of device memory vs. 46510 MiB of free \
            device memory
            0.01.072.934 I llama_prepare_model_devices: using device Vulkan1 (AMD Radeon(TM) Graphics) (unknown id) \
            - 46510 MiB free
            0.01.968.008 I load_tensors: offloaded 43/43 layers to GPU
            0.01.968.013 I load_tensors:      Vulkan1 model buffer size =  2851.04 MiB
            0.01.968.014 I load_tensors:  Vulkan_Host model buffer size =  2192.00 MiB
            0.03.196.295 I llama_kv_cache:    Vulkan1 KV buffer size =   128.00 MiB
            0.03.217.792 I llama_kv_cache:    Vulkan1 KV buffer size =    40.00 MiB
            0.03.262.792 I sched_reserve:    Vulkan1 compute buffer size =   131.02 MiB
            """;

    @Test
    @DisplayName("every layer on the RTX: its device, 43/43 layers and 3150 MiB of GPU memory")
    void allLayersOnTheDiscreteGpu() {
        LlamaStartup startup = LlamaStartup.parse(ALL_ON_RTX);
        assertEquals(List.of(new LlamaStartup.Device("Vulkan0", "NVIDIA GeForce RTX 4070 Laptop GPU", 7948, 7180),
                new LlamaStartup.Device("Vulkan1", "AMD Radeon(TM) Graphics", 48958, 46510)), startup.available(),
                "the processor's line is not a GPU device");
        assertEquals(List.of(new LlamaStartup.UsedDevice("Vulkan0", "NVIDIA GeForce RTX 4070 Laptop GPU",
                "0000:01:00.0", 7177)), startup.used());
        assertEquals(OptionalInt.of(43), startup.offloadedLayers());
        assertEquals(OptionalInt.of(43), startup.totalLayers());
        assertTrue(startup.onGpu());
        assertTrue(startup.allLayersOnGpu());
        assertEquals(43, startup.gpuLayers());
        assertEquals(2851.04, startup.gpuModelMiB(), 0.001);
        assertEquals(3150.06, startup.gpuTotalMiB(), 0.001, "llama.cpp's own projection was 3150 MiB");
        assertEquals(OptionalLong.of(3150), startup.projectedMiB());
        assertEquals(OptionalLong.of(7177), startup.freeAtFitMiB());
        assertEquals(Optional.of("gemma-4-E4B-it"), startup.modelName());
        assertEquals(OptionalInt.of(8192), startup.contextTokens());
        assertEquals("43/43 layers on NVIDIA GeForce RTX 4070 Laptop GPU (Vulkan0), 3150 MiB of GPU memory",
                startup.offloadLine());
        assertEquals(Optional.empty(), startup.shortfall());
        assertTrue(startup.errors().isEmpty());
    }

    @Test
    @DisplayName("part of the layers on the RTX: the shortfall says how many fit and what was free")
    void partialOffload() {
        LlamaStartup startup = LlamaStartup.parse(HALF_ON_RTX);
        assertTrue(startup.onGpu());
        assertFalse(startup.allLayersOnGpu());
        assertEquals(21, startup.gpuLayers());
        assertEquals(1848.12, startup.gpuTotalMiB(), 0.001, "the processor's KV buffers are not counted");
        assertEquals(Optional.of("only 21 of 43 layers fit in 7177 MiB free on the GPU when it started; the rest run"
                + " on the processor"), startup.shortfall());
    }

    @Test
    @DisplayName("a layer count the player set is not reported as memory that ran out")
    void requestedLayersAreNoShortfall() {
        LlamaStartup startup = LlamaStartup.parse(HALF_ON_RTX);
        assertEquals(Optional.empty(), startup.shortfall(OptionalInt.of(21)), "21 layers asked for, 21 on the GPU");
        assertEquals(Optional.empty(), startup.shortfall(OptionalInt.of(5)));
        assertTrue(startup.shortfall(OptionalInt.of(30)).orElseThrow().startsWith("only 21 of 43 layers fit"),
                "30 asked for and 21 placed is a real shortfall");
        assertTrue(startup.shortfall(OptionalInt.empty()).isPresent(), "automatic layers: the memory is the reason");
    }

    @Test
    @DisplayName("GPU buffers are told from host buffers by exclusion, so a backend's own names count as GPU memory")
    void gpuBuffersByExclusion() {
        // Constructed, not captured: Metal's buffer names were not seen on this machine, which is why the rule names
        // the host's buffers (CPU*, AMX, *_Host) rather than the GPUs'.
        LlamaStartup startup = LlamaStartup.parse("""
                load_tensors: offloaded 36/36 layers to GPU
                load_tensors:   CPU_Mapped model buffer size =   100.00 MiB
                load_tensors:          AMX model buffer size =    50.00 MiB
                load_tensors: Metal_Mapped model buffer size =  1400.00 MiB
                llama_kv_cache:      Metal KV buffer size =    60.00 MiB
                sched_reserve:  Vulkan_Host compute buffer size =    50.00 MiB
                """);
        assertTrue(startup.onGpu());
        assertEquals(1460.0, startup.gpuTotalMiB(), 0.001);
    }

    @Test
    @DisplayName("the processor build's \"offloaded 43/43 layers to GPU\" is not GPU use")
    void theProcessorBuildIsNotAGpu() {
        LlamaStartup startup = LlamaStartup.parse(PROCESSOR_BUILD);
        assertEquals(OptionalInt.of(43), startup.offloadedLayers(), "it does print the line");
        assertFalse(startup.onGpu());
        assertEquals(0, startup.gpuLayers());
        assertTrue(startup.available().isEmpty());
        assertTrue(startup.used().isEmpty());
        assertEquals("on the processor: no layer is on a GPU", startup.offloadLine());
        assertEquals("processor", startup.deviceNames());
        assertTrue(startup.shortfall().orElseThrow().startsWith("llama-server found no GPU device"));
        assertEquals(OptionalLong.empty(), startup.projectedMiB(), "host memory is not device memory");
    }

    @Test
    @DisplayName("the integrated Radeon chosen with --device Vulkan1 is named as the device used")
    void integratedDevice() {
        LlamaStartup startup = LlamaStartup.parse(ALL_ON_RADEON);
        assertEquals("AMD Radeon(TM) Graphics (Vulkan1)", startup.deviceNames());
        assertEquals("unknown id", startup.used().get(0).busId());
        assertEquals(3150.06, startup.gpuTotalMiB(), 0.001, "Vulkan_Host is main memory, not the GPU's");
        assertTrue(startup.allLayersOnGpu());
    }

    @Test
    @DisplayName("--list-devices: the Vulkan build lists both GPUs, the processor build none")
    void deviceLists() {
        String vulkan = """
                Available devices:
                  Vulkan0: NVIDIA GeForce RTX 4070 Laptop GPU (7948 MiB, 7180 MiB free)
                  Vulkan1: AMD Radeon(TM) Graphics (48958 MiB, 46510 MiB free)
                """;
        assertEquals(List.of(new LlamaStartup.Device("Vulkan0", "NVIDIA GeForce RTX 4070 Laptop GPU", 7948, 7180),
                new LlamaStartup.Device("Vulkan1", "AMD Radeon(TM) Graphics", 48958, 46510)),
                LlamaStartup.parseDeviceList(vulkan));
        assertTrue(LlamaStartup.parseDeviceList("Available devices:\n  (none)\n").isEmpty());
    }

    @Test
    @DisplayName("error lines are kept, bounded, and a start that found no device says so")
    void errorsAreKept() {
        StringBuilder log = new StringBuilder("error: invalid argument: --device Vulkan7\n");
        for (int i = 0; i < 20; i++) {
            log.append("0.00.0").append(i).append(".000 E ggml_vulkan: Device memory allocation of size 1 failed\n");
        }
        LlamaStartup startup = LlamaStartup.parse(log.toString());
        assertEquals(LlamaStartup.MAX_ERRORS, startup.errors().size());
        assertEquals("error: invalid argument: --device Vulkan7", startup.errors().get(0));
        assertTrue(startup.shortfall().orElseThrow().contains("invalid argument"), startup.shortfall().toString());
        assertEquals(LlamaStartup.parse(""), LlamaStartup.parse("\n\n"), "an empty log says nothing");
    }
}
