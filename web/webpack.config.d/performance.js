// The whole game engine is one .wasm file of about 1.4 MiB, which is far over webpack's default limit of 244 KiB.
// This limit warns when the engine grows well past that.
config.performance = { ...config.performance, maxAssetSize: 2 * 1024 * 1024 };
