#import <Foundation/Foundation.h>
#import <CoreMedia/CoreMedia.h>
@class RTCPeerConnectionFactory;

NS_ASSUME_NONNULL_BEGIN
@interface CallAudioDevice : NSObject
@property(atomic) BOOL micEnabled;
@property(atomic) BOOL mixEnabled;
@property(atomic, copy, nullable) void (^failure)(BOOL input);
@property(atomic, readonly) BOOL isInitialized;
- (RTCPeerConnectionFactory *)makeFactory;
- (void)selectInput:(BOOL)input device:(UInt32)device;
- (void)enqueueAudio:(CMSampleBufferRef)sample;
@end
NS_ASSUME_NONNULL_END
