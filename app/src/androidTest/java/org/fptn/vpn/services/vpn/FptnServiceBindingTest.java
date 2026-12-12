// SPDX-License-Identifier: GPL-3.0-or-later
package com.foxnet.app.services.vpn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.net.VpnService;
import android.os.IBinder;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class FptnServiceBindingTest {
    private final FptnService service = new FptnService();

    @Test
    public void localActionReturnsTheSameBinderForThisService() {
        Intent intent = new Intent(FptnService.ACTION_BIND);
        IBinder binder = service.onBind(intent);

        assertTrue(binder instanceof FptnService.LocalBinder);
        assertSame(service, ((FptnService.LocalBinder) binder).getService());
        assertSame(binder, service.onBind(intent));
    }

    @Test
    public void systemActionReturnsThePlatformVpnBinder() {
        Intent intent = new Intent(VpnService.SERVICE_INTERFACE);
        IBinder expected = new VpnService().onBind(intent);
        IBinder actual = service.onBind(intent);

        assertNotNull(expected);
        assertNotNull(actual);
        assertEquals(expected.getClass(), actual.getClass());
    }

    @Test
    public void unknownActionReturnsNull() {
        assertNull(service.onBind(new Intent("test.UNKNOWN_BIND_ACTION")));
    }

    @Test
    public void intentWithoutActionReturnsNull() {
        assertNull(service.onBind(new Intent()));
    }
}
