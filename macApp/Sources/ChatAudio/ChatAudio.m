#import "ChatAudio.h"
#import <WebRTC/WebRTC.h>
#import <AudioUnit/AudioUnit.h>
#import <stdatomic.h>
#import <math.h>

// M150's macOS slice exposes the injectable factory but only forward-declares
// the protocol. These are the delegate selectors used by the pinned SDK.
typedef OSStatus (^ReadPCM)(AudioUnitRenderActionFlags *, const AudioTimeStamp *, NSInteger, UInt32, AudioBufferList *);
typedef OSStatus (^WritePCM)(AudioUnitRenderActionFlags *, const AudioTimeStamp *, NSInteger, UInt32,
                             const AudioBufferList *, void *, void *);
@protocol AudioDelegate <NSObject>
@property(nonatomic, readonly) ReadPCM getPlayoutData;
@property(nonatomic, readonly) WritePCM deliverRecordedData;
- (void)notifyAudioInputInterrupted;
- (void)notifyAudioOutputInterrupted;
- (void)notifyAudioInputParametersChange;
- (void)notifyAudioOutputParametersChange;
- (void)dispatchAsync:(dispatch_block_t)block;
@end

// A bounded, single producer / single consumer buffer. The input callback
// must never block on ScreenCaptureKit, invoke UI code or allocate memory.
enum { FIFO = 8192, MAX_FRAMES = 8192 };
typedef struct {
    AudioUnit unit;
    AudioDeviceID device;
    Float64 rate, duration;
    BOOL running, initialized, wanted;
} Route;

@implementation CallAudioDevice {
    id<AudioDelegate> _delegate;
    ReadPCM _play;
    WritePCM _record;
    Route _input, _output;
    int16_t _pcm[MAX_FRAMES];
    float _system[FIFO];
    atomic_uint _head, _tail;
    atomic_bool _mic, _mix;
    double _phase;
}
- (instancetype)init {
    if ((self = [super init])) {
        atomic_init(&_mic, true);
        atomic_init(&_mix, false);
        atomic_init(&_head, 0);
        atomic_init(&_tail, 0);
    }
    return self;
}

- (RTCPeerConnectionFactory *)makeFactory {
    return [[RTCPeerConnectionFactory alloc] initWithEncoderFactory:[RTCDefaultVideoEncoderFactory new]
                                                    decoderFactory:[RTCDefaultVideoDecoderFactory new]
                                                       audioDevice:(id<RTCAudioDevice>)self];
}
- (BOOL)micEnabled { return atomic_load(&_mic); }
- (void)setMicEnabled:(BOOL)value { atomic_store(&_mic, value); }
- (BOOL)mixEnabled { return atomic_load(&_mix); }
- (void)setMixEnabled:(BOOL)value { atomic_store(&_mix, value); }

- (void)enqueueAudio:(CMSampleBufferRef)sample {
    if (!atomic_load(&_mix) || !CMSampleBufferDataIsReady(sample)) return;
    const AudioStreamBasicDescription *asbd = CMAudioFormatDescriptionGetStreamBasicDescription(
        CMSampleBufferGetFormatDescription(sample));
    if (!asbd || asbd->mFormatID != kAudioFormatLinearPCM || !(asbd->mFormatFlags & kAudioFormatFlagIsFloat)
        || asbd->mChannelsPerFrame != 1 || asbd->mBitsPerChannel != 32 || asbd->mSampleRate != 48000) return;
    AudioBufferList list;
    CMBlockBufferRef block = NULL;
    if (CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(sample, NULL, &list, sizeof(list), NULL, NULL, 0, &block)) return;
    unsigned head = atomic_load(&_head), tail = atomic_load(&_tail);
    const float *samples = list.mBuffers[0].mData;
    unsigned count = MIN(list.mBuffers[0].mDataByteSize / (unsigned)sizeof(float), FIFO - (head - tail));
    for (unsigned i = 0; i < count; ++i) _system[(head+i) % FIFO] = samples[i];
    atomic_store(&_head, head + count);
    if (block) CFRelease(block);
}

static OSStatus recordPCM(void *context, AudioUnitRenderActionFlags *flags, const AudioTimeStamp *time,
                          UInt32 bus, UInt32 count, AudioBufferList *unused) {
    __unsafe_unretained CallAudioDevice *d = (__bridge CallAudioDevice *)context;
    if (count > MAX_FRAMES) return kAudioUnitErr_TooManyFramesToProcess;
    AudioBufferList list = {1, {{1, count * sizeof(int16_t), d->_pcm}}};
    OSStatus result = AudioUnitRender(d->_input.unit, flags, time, 1, count, &list);
    if (result) return result;
    bool mic = atomic_load(&d->_mic), mix = atomic_load(&d->_mix);
    unsigned tail = atomic_load(&d->_tail), head = atomic_load(&d->_head);
    if (!mix) tail = head;
    double step = 48000.0 / d->_input.rate;
    for (unsigned i = 0; i < count; ++i) {
        float sample = mic ? d->_pcm[i] : 0;
        if (tail != head) {
            sample += d->_system[tail % FIFO] * 24576;
            d->_phase += step;
            unsigned skip = (unsigned)d->_phase;
            tail += MIN(skip, head - tail);
            d->_phase -= skip;
        }
        d->_pcm[i] = (int16_t)fmaxf(-32768, fminf(32767, sample));
    }
    atomic_store(&d->_tail, tail);
    return d->_record(flags, time, 1, count, &list, NULL, NULL);
}

static OSStatus playPCM(void *context, AudioUnitRenderActionFlags *flags, const AudioTimeStamp *time,
                        UInt32 bus, UInt32 count, AudioBufferList *buffers) {
    __unsafe_unretained CallAudioDevice *d = (__bridge CallAudioDevice *)context;
    return d->_play(flags, time, 0, count, buffers);
}

static void disposeRoute(Route *route) {
    if (route->unit) {
        AudioOutputUnitStop(route->unit);
        AudioUnitUninitialize(route->unit);
        AudioComponentInstanceDispose(route->unit);
        route->unit = NULL;
    }
    route->initialized = route->running = NO;
}

static double deviceProperty(AudioDeviceID device, AudioObjectPropertySelector selector, BOOL integer) {
    AudioObjectPropertyAddress address = {selector, kAudioObjectPropertyScopeGlobal, kAudioObjectPropertyElementMain};
    UInt32 frames = 0, size = integer ? sizeof(frames) : sizeof(Float64);
    Float64 rate = 0;
    if (AudioObjectGetPropertyData(device, &address, 0, NULL, &size, integer ? (void *)&frames : (void *)&rate)) return 0;
    return integer ? frames : rate;
}

- (BOOL)configure:(BOOL)input {
    Route *r = input ? &_input : &_output;
    if (r->initialized) return YES;
    if (!r->device || !_delegate) return NO;
    AudioComponentDescription desc = {kAudioUnitType_Output, kAudioUnitSubType_HALOutput, kAudioUnitManufacturer_Apple, 0, 0};
    AudioComponent component = AudioComponentFindNext(NULL, &desc);
    if (!component || AudioComponentInstanceNew(component, &r->unit)) return NO;
    UInt32 yes = 1, no = 0;
    AudioUnit unit = r->unit;
    if (input && (AudioUnitSetProperty(unit, kAudioOutputUnitProperty_EnableIO, kAudioUnitScope_Input, 1, &yes, sizeof(yes)) ||
                  AudioUnitSetProperty(unit, kAudioOutputUnitProperty_EnableIO, kAudioUnitScope_Output, 0, &no, sizeof(no)))) goto fail;
    if (AudioUnitSetProperty(unit, kAudioOutputUnitProperty_CurrentDevice, kAudioUnitScope_Global, 0, &r->device, sizeof(r->device))) goto fail;
    r->rate = deviceProperty(r->device, kAudioDevicePropertyNominalSampleRate, NO);
    if (r->rate < 8000) goto fail;
    r->duration = deviceProperty(r->device, kAudioDevicePropertyBufferFrameSize, YES) / r->rate;
    AudioStreamBasicDescription format = {r->rate, kAudioFormatLinearPCM, kAudioFormatFlagIsSignedInteger |
                                          kAudioFormatFlagIsPacked | kAudioFormatFlagsNativeEndian, 2, 1, 2, 1, 16, 0};
    if (AudioUnitSetProperty(unit, kAudioUnitProperty_StreamFormat, input ? kAudioUnitScope_Output : kAudioUnitScope_Input,
                             input ? 1 : 0, &format, sizeof(format))) goto fail;
    AURenderCallbackStruct cb = {input ? recordPCM : playPCM, (__bridge void *)self};
    if (AudioUnitSetProperty(unit, input ? kAudioOutputUnitProperty_SetInputCallback : kAudioUnitProperty_SetRenderCallback,
                             input ? kAudioUnitScope_Global : kAudioUnitScope_Input, 0, &cb, sizeof(cb))
        || AudioUnitInitialize(unit)) goto fail;
    r->initialized = YES;
    return YES;
fail:
    disposeRoute(r);
    return NO;
}

- (void)selectInput:(BOOL)input device:(UInt32)device {
    id<AudioDelegate> delegate;
    @synchronized (self) {
        delegate = _delegate;
        if (!delegate) {
            Route *selected = input ? &_input : &_output;
            selected->device = device;
            selected->rate = deviceProperty(device, kAudioDevicePropertyNominalSampleRate, NO);
            selected->duration = selected->rate > 0
                ? deviceProperty(device, kAudioDevicePropertyBufferFrameSize, YES) / selected->rate : 0;
            return;
        }
    }
    [delegate dispatchAsync:^{
        if (!self->_delegate) return;
        Route *r = input ? &self->_input : &self->_output;
        BOOL wasRunning = r->wanted, configured = r->initialized || r->wanted;
        AudioDeviceID previous = r->device;
        disposeRoute(r);
        r->device = device;
        if (!configured) return;
        if (input) [self->_delegate notifyAudioInputInterrupted]; else [self->_delegate notifyAudioOutputInterrupted];
        if (![self configure:input]) {
            r->device = previous;
            [self configure:input];
            [self reportFailure:input];
        }
        if (input) [self->_delegate notifyAudioInputParametersChange]; else [self->_delegate notifyAudioOutputParametersChange];
        if (wasRunning) [self start:input];
    }];
}

- (void)reportFailure:(BOOL)input {
    void (^failure)(BOOL) = self.failure;
    if (failure) failure(input);
}
- (BOOL)start:(BOOL)input {
    Route *route = input ? &_input : &_output;
    route->wanted = YES;
    if (route->running) return YES;
    if (![self configure:input] || AudioOutputUnitStart(route->unit)) {
        [self reportFailure:input];
        return NO;
    }
    return route->running = YES;
}
- (double)deviceInputSampleRate { return _input.rate ?: 48000; }
- (double)deviceOutputSampleRate { return _output.rate ?: 48000; }
- (NSTimeInterval)inputIOBufferDuration { return _input.duration ?: 0.01; }
- (NSTimeInterval)outputIOBufferDuration { return _output.duration ?: 0.01; }
- (NSInteger)inputNumberOfChannels { return 1; }
- (NSInteger)outputNumberOfChannels { return 1; }
- (NSTimeInterval)inputLatency { return self.inputIOBufferDuration; }
- (NSTimeInterval)outputLatency { return self.outputIOBufferDuration; }
- (BOOL)isInitialized { @synchronized (self) { return _delegate != nil; } }
- (BOOL)initializeWithDelegate:(id<AudioDelegate>)delegate {
    @synchronized (self) {
        _delegate = delegate;
        _play = delegate.getPlayoutData;
        _record = delegate.deliverRecordedData;
        return YES;
    }
}
- (BOOL)terminateDevice {
    @synchronized (self) {
        _input.wanted = _output.wanted = NO;
        disposeRoute(&_input);
        disposeRoute(&_output);
        _record = nil;
        _play = nil;
        _delegate = nil;
        return YES;
    }
}
- (BOOL)isPlayoutInitialized { return _output.initialized; }
- (BOOL)initializePlayout { return [self configure:NO]; }
- (BOOL)isPlaying { return _output.running; }
- (BOOL)startPlayout { return [self start:NO]; }
- (BOOL)stopPlayout { _output.wanted = NO; disposeRoute(&_output); return YES; }
- (BOOL)isRecordingInitialized { return _input.initialized; }
- (BOOL)initializeRecording { return [self configure:YES]; }
- (BOOL)isRecording { return _input.running; }
- (BOOL)startRecording { return [self start:YES]; }
- (BOOL)stopRecording { _input.wanted = NO; disposeRoute(&_input); return YES; }
- (void)dealloc { disposeRoute(&_input); disposeRoute(&_output); }
@end
