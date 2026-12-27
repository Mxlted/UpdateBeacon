package com.finndog.updatebeacon.notifications;

import com.finndog.updatebeacon.core.UpdateInfo;
import java.util.List;

public interface Notifier {
   void notify(List<UpdateInfo> var1);

   boolean enabled();
}
