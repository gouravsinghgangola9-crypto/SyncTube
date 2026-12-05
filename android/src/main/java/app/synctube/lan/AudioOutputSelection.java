package app.synctube.lan;

import java.util.List;

final class AudioOutputSelection {
    static final int AUTOMATIC = -1;

    record Device(int id, String label, boolean bluetooth) {}

    private int choice = AUTOMATIC;
    private Device target;

    int choice() {
        return choice;
    }

    Device target() {
        return target;
    }

    void choose(int id, List<Device> available) {
        if (id == AUTOMATIC || find(id, available) != null) choice = id;
        update(available);
    }

    void update(List<Device> available) {
        Device selected = find(choice, available);
        if (selected != null) {
            target = selected;
            return;
        }

        Device speaker = null;
        Device bluetooth = null;
        for (Device device : available) {
            if (!device.bluetooth()) {
                if (speaker == null) speaker = device;
            } else if (bluetooth == null || (target != null && device.id() == target.id())) {
                bluetooth = device;
            }
        }
        // Restore automatic routing when a manual choice is disconnected.
        choice = AUTOMATIC;
        target = bluetooth != null ? bluetooth : speaker;
    }

    private static Device find(int id, List<Device> devices) {
        for (Device device : devices) {
            if (device.id() == id) return device;
        }
        return null;
    }

    static boolean confirmsExclusiveRoute(int desiredId, int routedId, int routeCount) {
        return desiredId != AUTOMATIC && routeCount == 1 && desiredId == routedId;
    }
}
