using StarControl.Core.Core;
using StarControl.Core.Protocol;
using Xunit;

namespace StarControl.Core.Tests
{
    public class WantedControllerTests
    {
        private static WantedController Controller() => new WantedController();

        [Fact]
        public void NormalModeNeverRewritesTheGameValue()
        {
            var controller = Controller();
            Assert.Null(controller.Apply(3, true, true));
            Assert.Equal(3, controller.Snapshot().WantedLevel);
        }

        [Fact]
        public void SetLevelIsAppliedOnTheNextTickOnly()
        {
            var controller = Controller();
            Assert.Equal(4, controller.SetLevel(4));
            Assert.Equal(4, controller.Apply(0, true, true));
            Assert.Null(controller.Apply(4, true, true));
        }

        [Fact]
        public void SetLevelRejectsOutOfRangeValues()
        {
            var controller = Controller();
            Assert.Equal(ErrorCodes.InvalidLevel, Assert.Throws<ProtocolException>(() => controller.SetLevel(6)).Code);
            Assert.Equal(ErrorCodes.InvalidLevel, Assert.Throws<ProtocolException>(() => controller.SetLevel(-1)).Code);
        }

        [Fact]
        public void LockedModePinsTheLevelEveryTick()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Locked, 3);
            Assert.Equal(3, controller.Apply(0, true, true));
            Assert.Equal(3, controller.Apply(5, true, true));
            Assert.Null(controller.Apply(3, true, true));
            Assert.Equal(ControlMode.Locked, controller.Snapshot().Mode);
            Assert.Equal(3, controller.Snapshot().LockedLevel);
        }

        [Fact]
        public void LockedModeCanBeRetargetedWithSetLevel()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Locked, 2);
            controller.SetLevel(5);
            Assert.Equal(5, controller.Snapshot().LockedLevel);
            Assert.Equal(5, controller.Apply(2, true, true));
        }

        [Fact]
        public void MaxModeCapsTheLevel()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Max, 2);
            Assert.Null(controller.Apply(1, true, true));
            Assert.Null(controller.Apply(2, true, true));
            Assert.Equal(2, controller.Apply(5, true, true));
        }

        [Fact]
        public void MaxModeClampsExplicitSetLevel()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Max, 2);
            Assert.Equal(2, controller.SetLevel(5));
        }

        [Fact]
        public void NeverModeForcesZero()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Never, null);
            Assert.Equal(0, controller.Apply(5, true, true));
            Assert.Null(controller.Apply(0, true, true));
        }

        [Fact]
        public void NeverModeReportsZeroBeforeTheNextGameTick()
        {
            var controller = Controller();
            controller.Apply(4, true, true);
            controller.SetMode(ControlMode.Never, null);
            Assert.Equal(0, controller.Snapshot().WantedLevel);
        }

        [Fact]
        public void NeverModeRejectsSetLevel()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Never, null);
            var ex = Assert.Throws<ProtocolException>(() => controller.SetLevel(3));
            Assert.Equal(ErrorCodes.ModeConflict, ex.Code);
        }

        [Fact]
        public void SwitchingBackToNormalStopsEnforcing()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Never, null);
            controller.SetMode(ControlMode.Normal, null);
            Assert.Null(controller.Apply(4, true, true));
            Assert.Equal(4, controller.Snapshot().WantedLevel);
        }

        [Fact]
        public void ModesAreMutuallyExclusive()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Locked, 2);
            controller.SetMode(ControlMode.Max, 3);
            Assert.Equal(ControlMode.Max, controller.Snapshot().Mode);
            Assert.Null(controller.Apply(1, true, true));
        }

        [Fact]
        public void SwitchingModesKeepsTheRememberedLevels()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Locked, 4);
            controller.SetMode(ControlMode.Max, 2);
            controller.SetMode(ControlMode.Normal, null);
            var snapshot = controller.Snapshot();
            Assert.Equal(4, snapshot.LockedLevel);
            Assert.Equal(2, snapshot.MaxLevel);
        }

        [Fact]
        public void SnapshotReportsGameAndPlayerFlags()
        {
            var controller = Controller();
            controller.Apply(2, true, true);
            Assert.True(controller.Snapshot().GameRunning);
            Assert.True(controller.Snapshot().PlayerAlive);

            controller.ReportGameInactive();
            Assert.False(controller.Snapshot().GameRunning);
            Assert.False(controller.Snapshot().PlayerAlive);
        }

        [Fact]
        public void ReportGamePausedKeepsTheLastLevelAndPendingRequest()
        {
            var controller = Controller();
            controller.Apply(3, true, true);
            controller.SetLevel(5);
            controller.ReportGamePaused();

            var snapshot = controller.Snapshot();
            Assert.False(snapshot.GameRunning);
            Assert.False(snapshot.PlayerAlive);
            Assert.Equal(3, snapshot.WantedLevel);
            // Resuming applies the request that was queued while paused.
            Assert.Equal(5, controller.Apply(3, true, true));
        }

        [Fact]
        public void ReportGameInactiveDropsPendingLevel()
        {
            var controller = Controller();
            controller.SetLevel(5);
            controller.ReportGameInactive();
            Assert.Null(controller.Apply(0, true, true));
        }

        [Fact]
        public void RemoteChangesProduceOneReadableNotice()
        {
            var controller = Controller();
            Assert.Null(controller.ConsumeRemoteNotice());

            controller.SetLevel(4, fromNetwork: true);
            Assert.Equal("wanted level set to 4", controller.ConsumeRemoteNotice());
            Assert.Null(controller.ConsumeRemoteNotice());

            controller.SetMode(ControlMode.Locked, 2, fromNetwork: true);
            Assert.Equal("locked at 2 star(s)", controller.ConsumeRemoteNotice());

            controller.SetMode(ControlMode.Max, 3, fromNetwork: true);
            Assert.Equal("max wanted level 3 star(s)", controller.ConsumeRemoteNotice());

            controller.SetMode(ControlMode.Never, null, fromNetwork: true);
            Assert.Equal("never wanted on", controller.ConsumeRemoteNotice());

            controller.SetMode(ControlMode.Normal, null, fromNetwork: true);
            Assert.Equal("modes off, GTA controls the stars", controller.ConsumeRemoteNotice());
        }

        [Fact]
        public void RejectedRequestsDoNotProduceANotice()
        {
            var controller = Controller();
            controller.SetMode(ControlMode.Never, null);
            controller.ConsumeRemoteNotice();

            Assert.Throws<ProtocolException>(() => controller.SetLevel(3, fromNetwork: true));
            Assert.Null(controller.ConsumeRemoteNotice());
        }

        [Fact]
        public void LocalChangesDoNotQueueAHudNotice()
        {
            var controller = Controller();
            controller.SetLevel(4);
            controller.SetMode(ControlMode.Locked, 2);
            controller.SetMode(ControlMode.Never, null);

            Assert.Null(controller.ConsumeRemoteNotice());
        }

        [Fact]
        public void ComputeTargetDoesNotConsumePendingLevel()
        {
            var controller = Controller();
            Assert.Equal(0, controller.ComputeTarget(0));
            controller.SetLevel(3);
            Assert.Equal(2, controller.ComputeTarget(2));
            Assert.Equal(3, controller.Apply(2, true, true));
        }
    }
}
