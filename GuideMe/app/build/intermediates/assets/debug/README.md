# TensorFlow Lite Model Assets

## How to Add Your Model

1. **Prepare Your Model**: Train or obtain a TensorFlow Lite model (.tflite file) for obstacle detection
2. **Optimize for Mobile**: Ensure the model is quantized and optimized for mobile inference
3. **Add to Assets**: Place your .tflite model file in this directory
4. **Update MainActivity**: Update the `MODEL_PATH` constant to match your model filename

## Recommended Model Specifications

- **Input Size**: 640x480x3 (RGB)
- **Format**: TensorFlow Lite (.tflite)
- **Quantization**: INT8 or FP16 for better performance
- **Use Cases**: Object detection, obstacle detection, scene classification

## Example Models

You can use pre-trained models from:

- TensorFlow Hub (tensorflow.org/hub)
- MediaPipe Solutions (mediapipe.dev)
- Custom trained models using TensorFlow

## Model Integration Steps

1. Place your model file here (e.g., `obstacle_detection_model.tflite`)
2. Update `MODEL_PATH` in MainActivity.java
3. Uncomment the model loading line in `initializeServices()`
4. Customize the `getClassLabel()` method in TensorFlowLiteProcessor.java

## Performance Tips

- Use GPU delegation for better performance (already included)
- Test on target devices for optimal inference time
- Consider model size vs accuracy trade-offs
- Monitor battery usage during real-time inference

## Current Status

**Model Status**: Not loaded (placeholder implementation)  
**TensorFlow Lite**: ✅ Integrated  
**Camera Pipeline**: ✅ Ready  
**Real-time Processing**: ✅ Configured

To activate real-time inference, add your model file and uncomment the loading code.
