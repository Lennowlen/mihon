#import "AdsBridge.h"
#import <UnityAds/UnityAds.h>

@interface ReaderUnity : NSObject <UnityAdsInitializationDelegate, UnityAdsLoadDelegate, UnityAdsShowDelegate>
@property(copy) void (^status)(BOOL);
@property(copy) void (^completion)(BOOL);
@property(copy) NSString *pending;
@property(assign) BOOL showing;
@end

static ReaderUnity *ads;
static NSString *const rewardID = @"Rewarded_iOS";
static NSString *const interstitialID = @"Interstitial_iOS";

void ReaderStartAds(void (^status)(BOOL)) {
    if (!ads) ads = [ReaderUnity new];
    if ([UnityAds isInitialized]) { status(YES); return; }
    if (ads.status) return;
    ads.status = status;
    // Public CI always requests test ads. Enable live only in a reviewed, signed private build.
#if defined(READER_LIVE_ADS) && READER_LIVE_ADS && !DEBUG
    BOOL test = NO;
#else
    BOOL test = YES;
#endif
    [UnityAds initialize:@"6254027" testMode:test initializationDelegate:ads];
}

UIView *ReaderBanner(void) {
    UADSBannerView *banner = [[UADSBannerView alloc] initWithPlacementId:@"Banner_iOS" size:CGSizeMake(320, 50)];
    [banner load];
    return banner;
}

void ReaderShow(BOOL reward, void (^completion)(BOOL)) {
    if (!ads || ads.pending || ![UnityAds isInitialized]) { completion(NO); return; }
    ads.pending = reward ? rewardID : interstitialID;
    ads.completion = completion;
    [UnityAds load:ads.pending loadDelegate:ads];
    void (^ticket)(BOOL) = ads.completion;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 12 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
        if (ads.completion == ticket && !ads.showing) {
            ads.pending = nil;
            ads.completion = nil;
            ticket(NO);
        }
    });
}

@implementation ReaderUnity
- (void)initialized:(BOOL)success {
    dispatch_async(dispatch_get_main_queue(), ^{
        void (^callback)(BOOL) = self.status;
        self.status = nil;
        if (callback) callback(success);
    });
}
- (void)initializationComplete { [self initialized:YES]; }
- (void)initializationFailed:(UnityAdsInitializationError)error withMessage:(NSString *)message { [self initialized:NO]; }
- (void)finish:(NSString *)placement success:(BOOL)success {
    dispatch_async(dispatch_get_main_queue(), ^{
        if (![placement isEqualToString:self.pending]) return;
        void (^callback)(BOOL) = self.completion;
        self.pending = nil;
        self.showing = NO;
        self.completion = nil;
        if (callback) callback(success);
    });
}
- (void)unityAdsAdLoaded:(NSString *)placement {
    dispatch_async(dispatch_get_main_queue(), ^{
        if (![placement isEqualToString:self.pending] || self.showing) return;
        for (UIScene *scene in UIApplication.sharedApplication.connectedScenes) {
            if (scene.activationState != UISceneActivationStateForegroundActive || ![scene isKindOfClass:UIWindowScene.class]) continue;
            UIViewController *host = ((UIWindowScene *)scene).keyWindow.rootViewController;
            if (!host || host.presentedViewController) continue;
            self.showing = YES;
            [UnityAds show:host placementId:placement showDelegate:self];
            return;
        }
        [self finish:placement success:NO];
    });
}
- (void)unityAdsAdFailedToLoad:(NSString *)p withError:(UnityAdsLoadError)e withMessage:(NSString *)m { [self finish:p success:NO]; }
- (void)unityAdsShowComplete:(NSString *)p withFinishState:(UnityAdsShowCompletionState)state {
    [self finish:p success:state == kUnityShowCompletionStateCompleted];
}
- (void)unityAdsShowFailed:(NSString *)p withError:(UnityAdsShowError)e withMessage:(NSString *)m { [self finish:p success:NO]; }
- (void)unityAdsShowStart:(NSString *)p {}
- (void)unityAdsShowClick:(NSString *)p {}
@end
