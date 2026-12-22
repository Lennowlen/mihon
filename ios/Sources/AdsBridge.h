#import <UIKit/UIKit.h>
NS_ASSUME_NONNULL_BEGIN
void ReaderStartAds(void (^status)(BOOL));
UIView *ReaderBanner(void);
void ReaderShow(BOOL reward, void (^completion)(BOOL));
NS_ASSUME_NONNULL_END
