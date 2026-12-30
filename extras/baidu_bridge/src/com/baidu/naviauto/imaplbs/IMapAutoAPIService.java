package com.baidu.naviauto.imaplbs;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

public interface IMapAutoAPIService extends IInterface {
    String send(String str) throws RemoteException;

    void setSDKEventListener(IEventListener listener, String str) throws RemoteException;

    void removeSDKEventListener(String str) throws RemoteException;

    abstract class Stub extends Binder implements IMapAutoAPIService {
        private static final String DESCRIPTOR = "com.baidu.naviauto.imaplbs.IMapAutoAPIService";

        public Stub() {
            attachInterface(this, DESCRIPTOR);
        }

        public static IMapAutoAPIService asInterface(IBinder obj) {
            if (obj == null) return null;
            IInterface iin = obj.queryLocalInterface(DESCRIPTOR);
            if (iin instanceof IMapAutoAPIService) return (IMapAutoAPIService) iin;
            return new Proxy(obj);
        }

        @Override
        public IBinder asBinder() {
            return this;
        }

        @Override
        public boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == 1) {
                data.enforceInterface(DESCRIPTOR);
                String result = send(data.readString());
                reply.writeNoException();
                reply.writeString(result);
                return true;
            }
            if (code == 2) {
                data.enforceInterface(DESCRIPTOR);
                setSDKEventListener(IEventListener.Stub.asInterface(data.readStrongBinder()), data.readString());
                reply.writeNoException();
                return true;
            }
            if (code == 3) {
                data.enforceInterface(DESCRIPTOR);
                removeSDKEventListener(data.readString());
                reply.writeNoException();
                return true;
            }
            if (code == 1598968902) {
                reply.writeString(DESCRIPTOR);
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    }

    class Proxy implements IMapAutoAPIService {
        private final IBinder remote;

        public Proxy(IBinder remote) {
            this.remote = remote;
        }

        @Override
        public IBinder asBinder() {
            return remote;
        }

        @Override
        public String send(String str) throws RemoteException {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(Stub.DESCRIPTOR);
                data.writeString(str);
                remote.transact(1, data, reply, 0);
                reply.readException();
                return reply.readString();
            } finally {
                reply.recycle();
                data.recycle();
            }
        }

        @Override
        public void setSDKEventListener(IEventListener listener, String str) throws RemoteException {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(Stub.DESCRIPTOR);
                data.writeStrongBinder(listener != null ? listener.asBinder() : null);
                data.writeString(str);
                remote.transact(2, data, reply, 0);
                reply.readException();
            } finally {
                reply.recycle();
                data.recycle();
            }
        }

        @Override
        public void removeSDKEventListener(String str) throws RemoteException {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(Stub.DESCRIPTOR);
                data.writeString(str);
                remote.transact(3, data, reply, 0);
                reply.readException();
            } finally {
                reply.recycle();
                data.recycle();
            }
        }
    }
}